package com.readr.app.domain.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Version comparison and release-note formatting for the in-app updater. */
class UpdateLogicTest {

    // --- parseVersion -------------------------------------------------------

    @Test
    fun `parses v-prefixed semantic versions`() {
        assertEquals(listOf(1, 3, 0), UpdateLogic.parseVersion("v1.3.0"))
        assertEquals(listOf(1, 3, 0), UpdateLogic.parseVersion("V1.3.0"))
        assertEquals(listOf(1, 3, 0), UpdateLogic.parseVersion("1.3.0"))
        assertEquals(listOf(1, 3), UpdateLogic.parseVersion("1.3"))
        assertEquals(listOf(1, 3, 0), UpdateLogic.parseVersion("1.3.0-beta"))
        assertEquals(listOf(2, 0, 0), UpdateLogic.parseVersion("v2.0.0+build123"))
    }

    @Test
    fun `rejects non-numeric or empty versions`() {
        assertNull(UpdateLogic.parseVersion(""))
        assertNull(UpdateLogic.parseVersion("latest"))
        assertNull(UpdateLogic.parseVersion("1.x"))
        assertNull(UpdateLogic.parseVersion(".5"))
        assertNull(UpdateLogic.parseVersion("1."))
        assertNull(UpdateLogic.parseVersion("1..2"))
        assertNull(UpdateLogic.parseVersion("v-1.3.0"))
    }

    // --- isNewer ------------------------------------------------------------

    @Test
    fun `newer release tag triggers update`() {
        assertTrue(UpdateLogic.isNewer("v1.3.0", "1.2.0"))
        assertTrue(UpdateLogic.isNewer("1.3.0", "1.2.9"))
        assertTrue(UpdateLogic.isNewer("v2.0.0", "1.99.99"))
        assertTrue(UpdateLogic.isNewer("1.10.0", "1.9.0")) // numeric, not lexical
        assertTrue(UpdateLogic.isNewer("1.3", "1.2.99")) // missing components are zero
    }

    @Test
    fun `same or older release tag does not trigger update`() {
        assertFalse(UpdateLogic.isNewer("v1.3.0", "1.3.0"))
        assertFalse(UpdateLogic.isNewer("1.3", "1.3.0")) // 1.3 == 1.3.0
        assertFalse(UpdateLogic.isNewer("v1.2.0", "1.3.0"))
        assertFalse(UpdateLogic.isNewer("v1.2.9", "1.3.0"))
    }

    @Test
    fun `unparseable versions never trigger update`() {
        // Fail-safe: a malformed tag or version must never prompt the user.
        assertFalse(UpdateLogic.isNewer("latest", "1.2.0"))
        assertFalse(UpdateLogic.isNewer("", "1.2.0"))
        assertFalse(UpdateLogic.isNewer("v1.3.0", ""))
        assertFalse(UpdateLogic.isNewer("release-candidate", "1.2.0"))
    }

    // --- the 1.4.1 / v1.4.1.1 update loop regression -------------------------

    @Test
    fun `hotfix tag newer than the installed base version does prompt`() {
        // The v1.4.1.1 hotfix APK shipped with versionName still "1.4.1", so
        // before the fix the app prompted for it on every launch. The
        // comparison itself is correct — a 4-component tag IS newer — which
        // is why the hotfix build must carry a matching versionName bump.
        assertTrue(UpdateLogic.isNewer("v1.4.1.1", "1.4.1"))
    }

    @Test
    fun `installed hotfix version or newer stops the prompt`() {
        assertFalse(UpdateLogic.isNewer("v1.4.1.1", "1.4.1.1"))
        assertFalse(UpdateLogic.isNewer("v1.4.1.1", "1.4.2")) // shipped newer than the hotfix tag
        assertFalse(UpdateLogic.isNewer("v1.4.2", "1.4.2"))
    }

    // --- shouldPrompt: the complete decision ---------------------------------

    @Test
    fun `prompt fires only for a genuinely newer, not dismissed release`() {
        assertTrue(UpdateLogic.shouldPrompt("v1.4.2", "1.4.1", null))
        assertTrue(UpdateLogic.shouldPrompt("v1.4.2", "1.4.1", "v1.3.0")) // dismissed an older one
    }

    @Test
    fun `an already dismissed release never prompts again`() {
        // The exact loop the user reported: "Later" only silenced the
        // dialog for the session, so every restart re-showed it.
        assertFalse(UpdateLogic.shouldPrompt("v1.4.1.1", "1.4.1", "v1.4.1.1"))
        assertFalse(UpdateLogic.shouldPrompt("v1.4.2", "1.4.1", "v1.4.2"))
    }

    @Test
    fun `a newer release re-prompts after an older one was dismissed`() {
        assertTrue(UpdateLogic.shouldPrompt("v1.4.2", "1.4.1", "v1.4.1.1"))
        assertTrue(UpdateLogic.shouldPrompt("v1.4.2.1", "1.4.2", "v1.4.2"))
    }

    @Test
    fun `dismissal cannot suppress a prompt for the same version`() {
        // Dismissing must never silence a not-newer check on its own — the
        // comparison still has to pass.
        assertFalse(UpdateLogic.shouldPrompt("v1.4.1", "1.4.1", "v1.3.0"))
        assertFalse(UpdateLogic.shouldPrompt("v1.3.0", "1.4.1", "v1.3.0"))
    }

    // --- formatReleaseNotes -------------------------------------------------

    @Test
    fun `formats markdown release notes to plain text`() {
        val body = """
            ## What's new
            - **Vertical mode** — smooth scrolling
            - See [the docs](https://example.com/docs) for details
            `code tick` and a ![](https://example.com/i.png) image

            - plain bullet
        """.trimIndent()
        val notes = UpdateLogic.formatReleaseNotes(body)
        assertTrue(notes.contains("What's new"))
        assertFalse(notes.contains("##"))
        assertFalse(notes.contains("**"))
        assertFalse(notes.contains("`"))
        assertFalse(notes.contains("!["))
        assertFalse(notes.contains("](https"))
        assertTrue(notes.contains("•  Vertical mode — smooth scrolling"))
        assertTrue(notes.contains("See the docs for details"))
        assertTrue(notes.contains("•  plain bullet"))
        assertFalse(notes.contains("\n\n"))
    }

    @Test
    fun `blank notes fall back to a default message`() {
        assertEquals(
            "No release notes were provided for this version.",
            UpdateLogic.formatReleaseNotes(null),
        )
        assertEquals(
            "No release notes were provided for this version.",
            UpdateLogic.formatReleaseNotes("   "),
        )
    }

    // --- GitHubReleases DTO parsing ------------------------------------------

    @Test
    fun `parses a real-shaped releases payload ignoring unknown fields`() {
        val payload = """
            {
              "url": "https://api.github.com/repos/hasib-insights/READR/releases/1",
              "html_url": "https://github.com/hasib-insights/READR/releases/tag/v1.3.0",
              "author": { "login": "someone" },
              "tag_name": "v1.3.0",
              "name": "READR 1.3.0 — In-App Updates",
              "body": "## What's new\n- In-app update system",
              "draft": false,
              "prerelease": false,
              "created_at": "2026-12-25T00:00:00Z",
              "assets": [
                {
                  "url": "https://api.github.com/repos/hasib-insights/READR/releases/assets/1",
                  "id": 1,
                  "name": "RELEASE_NOTES.txt",
                  "size": 1234,
                  "browser_download_url": "https://github.com/hasib-insights/READR/releases/download/v1.3.0/RELEASE_NOTES.txt"
                },
                {
                  "url": "https://api.github.com/repos/hasib-insights/READR/releases/assets/2",
                  "id": 2,
                  "name": "READR.apk",
                  "size": 2048000,
                  "browser_download_url": "https://github.com/hasib-insights/READR/releases/download/v1.3.0/READR.apk"
                }
              ]
            }
        """.trimIndent()
        val dto = GitHubReleases.parse(payload)
        assertEquals("v1.3.0", dto.tagName)
        assertEquals("READR 1.3.0 — In-App Updates", dto.name)
        assertFalse(dto.draft)
        assertEquals(2, dto.assets.size)
        val apk = GitHubReleases.apkAsset(dto)
        assertTrue(apk != null && apk.name == "READR.apk")
        assertEquals(2048000L, apk!!.size)
        assertEquals(
            "https://github.com/hasib-insights/READR/releases/download/v1.3.0/READR.apk",
            apk.url,
        )
    }

    @Test
    fun `asset picker prefers the release apk over debug builds and non apks`() {
        fun asset(name: String) = GitHubAssetDto(name, 1000, "https://example.com/$name")
        val release = GitHubReleaseDto(
            tagName = "v1.3.0",
            assets = listOf(
                asset("READR-1.3.0-debug-test.apk"),
                asset("READR.apk"),
                asset("sources.zip"),
            ),
        )
        assertEquals("READR.apk", GitHubReleases.apkAsset(release)?.name)

        val withoutPreferred = release.copy(
            assets = listOf(asset("READR-1.3.0-debug-test.apk"), asset("sources.zip")),
        )
        assertEquals("READR-1.3.0-debug-test.apk", GitHubReleases.apkAsset(withoutPreferred)?.name)

        val noApks = release.copy(assets = listOf(asset("sources.zip"), asset("notes.txt")))
        assertNull(GitHubReleases.apkAsset(noApks))

        assertNull(GitHubReleases.apkAsset(release.copy(assets = emptyList())))
    }
}
