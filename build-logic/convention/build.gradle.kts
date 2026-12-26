plugins {
    `kotlin-dsl`
}

dependencies {
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.kotlin.gradlePlugin)

    // https://github.com/gradle/gradle/issues/15383#issuecomment-779893192
    compileOnly(files(libs::class.java.superclass.protectionDomain.codeSource.location))
}

gradlePlugin {
    plugins {
        register("androidApplication") {
            id = libs.plugins.ehviewer.android.application.get().pluginId
            implementationClass = "AndroidApplicationConventionPlugin"
        }
        register("multiplatformLibrary") {
            id = libs.plugins.ehviewer.multiplatform.library.asProvider().get().pluginId
            implementationClass = "MultiplatformLibraryConventionPlugin"
        }
        register("multiplatformLibraryCompose") {
            id = libs.plugins.ehviewer.multiplatform.library.compose.get().pluginId
            implementationClass = "MultiplatformLibraryComposeConventionPlugin"
        }
    }
}

kotlin {
    val javaVersion = libs.versions.java.get().toInt()
    jvmToolchain(javaVersion)
}
