#![cfg(feature = "jvm")]
//! Stable Kotlin JNI surface. Sessions and algorithms live in ehviewer_core.
mod readonly;
mod registry;
mod sessions;
use super::jvm::{ThrowingHasDefault, jni_throwing};
use anyhow::{Result, anyhow, ensure};
use ehviewer_core::{
    archive::{ArchiveSession, Limits, ReadOnlyPageBuffer, ZipWriter, write_zip},
    fd::clone_fd,
    hash,
};
use jni::{
    JNIEnv,
    objects::{
        GlobalRef, JByteBuffer, JClass, JMethodID, JObject, JString,
    },
    signature::ReturnType,
    sys::{jboolean, jint, jlong, jobject},
};
use jni_fn::jni_fn;
use registry::Registry;
use sessions::Sessions;
use std::sync::{Arc, Mutex, OnceLock};

static SESSIONS: OnceLock<Mutex<Sessions<ArchiveSession>>> = OnceLock::new();
static ZIP_WRITERS: OnceLock<Mutex<Sessions<Mutex<Option<ZipWriter>>>>> = OnceLock::new();

fn zip_writers() -> &'static Mutex<Sessions<Mutex<Option<ZipWriter>>>> {
    ZIP_WRITERS.get_or_init(|| Mutex::new(Sessions::new(4)))
}

fn sessions() -> &'static Mutex<Sessions<ArchiveSession>> {
    SESSIONS.get_or_init(|| Mutex::new(Sessions::new(4)))
}

fn session_for(handle: jlong) -> Result<Arc<ArchiveSession>> {
    sessions()
        .lock()
        .map_err(|_| anyhow!("Session registry poisoned"))?
        .get(handle)
}

fn open_session(fd: jint, size: jlong, sort: jboolean) -> Result<ArchiveSession> {
    ensure!(size > 0, "Invalid archive length");
    let file = unsafe { clone_fd(fd)? };
    // SAFETY: callers keep files stable for the lifetime of all sessions and page leases.
    unsafe { ArchiveSession::open(file, size as u64, sort != 0, Limits::default()) }
}
struct Buffer {
    object: GlobalRef,
    // Holds page ownership for the lifetime of the published read-only ByteBuffer.
    _data: ReadOnlyPageBuffer,
}
const BUFFER_BUDGET: usize = 512 << 20;
static BUFFERS: Mutex<Registry<Buffer>> = Mutex::new(Registry::new(128, BUFFER_BUDGET));
struct ReadOnlyMethod {
    // Pin the declaring class for the complete lifetime of the cached method ID.
    _class: GlobalRef,
    id: JMethodID,
}
static READONLY_METHOD: OnceLock<ReadOnlyMethod> = OnceLock::new();
fn readonly_view<'local>(
    env: &mut JNIEnv<'local>,
    direct: &JObject,
) -> Result<JByteBuffer<'local>> {
    if READONLY_METHOD.get().is_none() {
        let class = env.find_class("java/nio/ByteBuffer")?;
        let id = env.get_method_id(&class, "asReadOnlyBuffer", "()Ljava/nio/ByteBuffer;")?;
        let method = ReadOnlyMethod {
            _class: env.new_global_ref(class)?,
            id,
        };
        // Concurrent initializers may race; each computes the same method and pins its class.
        let _ = READONLY_METHOD.set(method);
    }
    let method = READONLY_METHOD.get().unwrap();
    // SAFETY: id belongs to the pinned java.nio.ByteBuffer class; direct is a JNI-constructed
    // ByteBuffer or an internal read-only template derived from one. The exact no-argument
    // signature returns a ByteBuffer object. JNI errors
    // still propagate; only redundant signature parsing/class/method lookup is skipped.
    let object =
        unsafe { env.call_method_unchecked(direct, method.id, ReturnType::Object, &[])? }.l()?;
    Ok(JByteBuffer::from(object))
}
// Preserve C's sentinel results for recoverable archive errors. No password/error content is logged.
fn sentinel<R: ThrowingHasDefault>(f: impl FnOnce() -> Result<R>) -> R {
    match std::panic::catch_unwind(std::panic::AssertUnwindSafe(f)) {
        Ok(Ok(value)) => value,
        _ => R::default(),
    }
}
fn publish(env: &mut JNIEnv, data: ReadOnlyPageBuffer) -> Result<jobject> {
    let address = data.as_slice().as_ptr().cast_mut() as usize;
    let len = data.as_slice().len();
    let retained_bytes = data.retained_bytes();
    // Ownership stays in _data until release of this exact Java object. Each lease gets a
    // fresh read-only Java view over the immutable native bytes.
    let view = readonly::view(env, &data)?;
    let global = env.new_global_ref(&view)?;
    let buffer = Buffer {
        object: global,
        _data: data,
    };
    // JNI allocation and global-reference creation do not hold the registry lock.
    BUFFERS
        .lock()
        .map_err(|_| anyhow!("Buffer lock poisoned"))?
        .insert(address, len, retained_bytes, buffer)?;
    Ok(view.into_raw())
}
fn release(env: &JNIEnv, buffer: &JByteBuffer) -> Result<()> {
    let address = env.get_direct_buffer_address(buffer)? as usize;
    let removed = BUFFERS
        .lock()
        .map_err(|_| anyhow!("Buffer lock poisoned"))?
        .remove(address, |b| Ok(env.is_same_object(buffer, b.object.as_obj())?))?;
    // Dropping a global reference or returning storage to its pool can run outside the registry.
    drop(removed);
    Ok(())
}
#[jni_fn("com.hippo.ehviewer.jni.HashKt")]
pub fn sha1(mut env: JNIEnv, _: JClass, fd: jint) -> jobject {
    jni_throwing(&mut env, |env| {
        // SAFETY: Java owns fd through this call; clone retains caller offset and ownership.
        let file = unsafe { clone_fd(fd)? };
        Ok(env.new_string(hash::sha1(file)?)?.into_raw())
    })
}
fn extract_for_reading(
    env: &mut JNIEnv,
    session: &ArchiveSession,
    index: jint,
) -> Result<jobject> {
    ensure!(index >= 0, "Invalid page index");
    let data = session.extract_readonly(index as usize)?;
    publish(env, data)
}

#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn openArchiveSession(
    mut env: JNIEnv,
    _: JClass,
    fd: jint,
    size: jlong,
    sort: jboolean,
) -> jlong {
    jni_throwing(&mut env, |_| {
        let archive = Arc::new(open_session(fd, size, sort)?);
        ensure!(!archive.is_empty(), "Archive has no content");
        sessions()
            .lock()
            .map_err(|_| anyhow!("Session registry poisoned"))?
            .add(archive)
    })
}

#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn closeArchiveSession(mut env: JNIEnv, _: JClass, handle: jlong) {
    jni_throwing(&mut env, |_| {
        let archive = sessions()
            .lock()
            .map_err(|_| anyhow!("Session registry poisoned"))?
            .remove(handle);
        drop(archive);
        Ok(())
    })
}

#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn archiveSessionPageCount(mut env: JNIEnv, _: JClass, handle: jlong) -> jint {
    jni_throwing(&mut env, |_| Ok(i32::try_from(session_for(handle)?.len())?))
}

#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn archiveSessionNeedsPassword(mut env: JNIEnv, _: JClass, handle: jlong) -> jboolean {
    jni_throwing(&mut env, |_| {
        Ok(session_for(handle)?.needs_password() as jboolean)
    })
}

#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn archiveSessionProvidePassword(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    password: JString,
) -> jboolean {
    sentinel(|| {
        let password: String = env.get_string(&password)?.into();
        Ok(session_for(handle)?.provide_password(&password)? as jboolean)
    })
}

#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn archiveSessionExtension(mut env: JNIEnv, _: JClass, handle: jlong, index: jint) -> jobject {
    jni_throwing(&mut env, |env| {
        ensure!(index >= 0, "Invalid page index");
        Ok(env
            .new_string(session_for(handle)?.extension(index as usize)?)?
            .into_raw())
    })
}

#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn archiveSessionRead(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    index: jint,
) -> jobject {
    sentinel(|| extract_for_reading(&mut env, session_for(handle)?.as_ref(), index))
}

#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn archiveSessionCopyTo(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
    index: jint,
    fd: jint,
) -> jboolean {
    sentinel(|| {
        ensure!(index >= 0, "Invalid page index");
        let file = unsafe { clone_fd(fd)? };
        session_for(handle)?.extract_to(index as usize, file)?;
        Ok(1)
    })
}
#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn trimArchiveCaches(mut env: JNIEnv, _: JClass) {
    jni_throwing(&mut env, |_| {
        let active = sessions()
            .lock()
            .map_err(|_| anyhow!("Session registry poisoned"))?
            .snapshot();
        for session in active {
            session.trim_caches();
        }
        Ok(())
    })
}
#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn releaseByteBuffer(mut env: JNIEnv, _: JClass, buffer: JByteBuffer) {
    jni_throwing(&mut env, |env| release(env, &buffer))
}
#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn beginZipWriter(mut env: JNIEnv, _: JClass, fd: jint) -> jlong {
    jni_throwing(&mut env, |_| {
        let output = unsafe { clone_fd(fd)? };
        let writer = Arc::new(Mutex::new(Some(ZipWriter::new(output)?)));
        zip_writers()
            .lock()
            .map_err(|_| anyhow!("ZIP registry poisoned"))?
            .add(writer)
    })
}

#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn appendZipEntry(mut env: JNIEnv, _: JClass, handle: jlong, fd: jint, name: JString) {
    jni_throwing(&mut env, |env| {
        let name: String = env.get_string(&name)?.into();
        let mut input = unsafe { clone_fd(fd)? };
        let writer = zip_writers()
            .lock()
            .map_err(|_| anyhow!("ZIP registry poisoned"))?
            .get(handle)?;
        writer
            .lock()
            .map_err(|_| anyhow!("ZIP writer poisoned"))?
            .as_mut()
            .ok_or_else(|| anyhow!("ZIP writer is closed"))?
            .append(&mut input, &name)
    })
}

#[jni_fn("com.hippo.ehviewer.jni.ArchiveKt")]
pub fn closeZipWriter(mut env: JNIEnv, _: JClass, handle: jlong, commit: jboolean) {
    jni_throwing(&mut env, |_| {
        let writer = zip_writers()
            .lock()
            .map_err(|_| anyhow!("ZIP registry poisoned"))?
            .remove(handle);
        if let Some(writer) = writer {
            let writer = writer
                .lock()
                .map_err(|_| anyhow!("ZIP writer poisoned"))?
                .take();
            if commit != 0 {
                writer
                    .ok_or_else(|| anyhow!("ZIP writer is closed"))?
                    .finish()?;
            }
        } else {
            ensure!(commit == 0, "ZIP writer is closed");
        }
        Ok(())
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn panics_and_errors_stay_inside_boundary() {
        assert_eq!(sentinel::<jint>(|| panic!("regression panic")), 0);
        assert_eq!(sentinel::<jint>(|| Err(anyhow!("regression error"))), 0);
        assert_eq!(sentinel::<jint>(|| Ok(7)), 7);
    }
}
