package com.hippo.ehviewer.updater

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tachiyomi.data.release.GithubArtifact
import tachiyomi.data.release.GithubArtifacts
import tachiyomi.data.release.GithubRepository
import tachiyomi.data.release.GithubWorkflowRun
import tachiyomi.data.release.GithubWorkflowRuns

class SnapshotUpdateTest {
    private val repo = "example/EhViewer"
    private val sha = "a".repeat(40)
    private fun run() = GithubWorkflowRun(
        id = 42,
        sha = sha,
        branch = "main",
        event = "push",
        status = "completed",
        conclusion = "success",
        path = ".github/workflows/ci.yml",
        repository = GithubRepository(repo),
    )
    private fun artifacts(): GithubArtifacts = GithubArtifacts(
        listOf(GithubArtifact(7L, "ehviewer-arm64-v8a", false, 100)),
    )

    @Test fun selectsOnlySuccessfulMainPushesFromThisWorkflowAndRepository() {
        val valid = run()
        assertTrue(valid.isSnapshotSource(repo))
        for (invalid in listOf(
            valid.copy(event = "pull_request"), valid.copy(event = "workflow_dispatch"), valid.copy(event = "schedule"),
            valid.copy(branch = "feature/test"), valid.copy(status = "in_progress"), valid.copy(conclusion = "failure"),
            valid.copy(path = ".github/workflows/other.yml"), valid.copy(sha = "main"), valid.copy(id = 0),
            valid.copy(repository = GithubRepository("other/EhViewer")), valid.copy(repository = null),
        )) {
            assertFalse(invalid.isSnapshotSource(repo))
        }
    }

    @Test fun requiresSingleLiveArm64Artifact() {
        val all = artifacts()
        assertEquals("ehviewer-arm64-v8a", all.snapshotArtifact { it.contains("arm64-v8a") }?.name)
        assertEquals(null, all.snapshotArtifact { it.contains("x86_64") })
        assertEquals(null, GithubArtifacts(emptyList()).snapshotArtifact { true })
        assertEquals(null, GithubArtifacts(all.artifacts + all.artifacts.first()).snapshotArtifact { true })
        for (bad in listOf(
            all.artifacts.first().copy(expired = true),
            all.artifacts.first().copy(bytes = 0),
            all.artifacts.first().copy(id = 0),
            all.artifacts.first().copy(name = "snapshot-diagnostics-$sha"),
        )) {
            assertEquals(null, GithubArtifacts(listOf(bad)).snapshotArtifact { true })
        }
    }

    @Test fun decodesPublicMetadataWithoutUsingADownloadCredential() {
        val json = """{"workflow_runs":[{"id":42,"head_sha":"$sha","head_branch":"main","event":"push","status":"completed","conclusion":"success","path":".github/workflows/ci.yml","head_repository":{"full_name":"$repo"},"html_url":"https://evil.invalid/ignored"}]}"""
        assertEquals(run(), Json { ignoreUnknownKeys = true }.decodeFromString<GithubWorkflowRuns>(json).runs.single())
    }

    @Test fun skipsIdenticalAndUntrustedRunsWithoutArtifactRequests() = runBlocking {
        for (runs in listOf(emptyList(), listOf(run()), listOf(run().copy(event = "pull_request")))) {
            assertEquals(null, findSnapshotUpdate("aaaaaaa", repo, runs, { true }) { error("Unexpected artifact request") })
        }
    }

    @Test fun boundsPublicApiRequestsWhenNoSnapshotIsAvailable() = runBlocking {
        var requests = 0
        val result = findSnapshotUpdate("bbbbbbb", repo, (1L..100L).map { run().copy(id = it) }, { true }) {
            requests++
            GithubArtifacts(emptyList())
        }
        assertEquals(null, result)
        assertEquals(10, requests)
    }

    @Test fun skipsIncompleteLatestRunAndOffersTheMatchingArtifactInTheBrowser() = runBlocking {
        val requests = mutableListOf<Long>()
        val result = findSnapshotUpdate("bbbbbbb", repo, listOf(run().copy(id = 43), run()), { it.contains("arm64-v8a") }) { id ->
            requests += id
            if (id == 43L) GithubArtifacts(emptyList()) else artifacts()
        }
        assertEquals(listOf(43L, 42L), requests)
        assertEquals(UpdateDelivery.BROWSER, result?.delivery)
        assertEquals("SNAPSHOT (aaaaaaa)", result?.version)
        assertEquals("CI snapshot build (aaaaaaa)", result?.changelog)
        assertEquals("https://github.com/$repo/actions/runs/42/artifacts/7", result?.downloadLink)
    }
}
