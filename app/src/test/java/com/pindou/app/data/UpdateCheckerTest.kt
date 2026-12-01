package com.pindou.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    // ---- 版本比较 ----

    @Test
    fun `相同版本返回 0`() {
        assertEquals(0, UpdateChecker.compareVersion("0.6.37", "0.6.37"))
        assertEquals(0, UpdateChecker.compareVersion("v0.6.37", "0.6.37"))
    }

    @Test
    fun `新版大于旧版`() {
        assertTrue(UpdateChecker.compareVersion("0.6.38", "0.6.37") > 0)
        assertTrue(UpdateChecker.compareVersion("0.7.0", "0.6.99") > 0)
        assertTrue(UpdateChecker.compareVersion("1.0.0", "0.9.9") > 0)
    }

    @Test
    fun `旧版小于新版`() {
        assertTrue(UpdateChecker.compareVersion("0.6.36", "0.6.37") < 0)
    }

    @Test
    fun `段数不同按 0 补齐`() {
        assertEquals(0, UpdateChecker.compareVersion("1.0", "1.0.0"))
        assertTrue(UpdateChecker.compareVersion("1.0.1", "1.0") > 0)
    }

    @Test
    fun `带后缀也能比较出主版本`() {
        assertTrue(UpdateChecker.compareVersion("0.6.38-beta", "0.6.37") > 0)
    }

    // ---- Gitee 解析 ----

    @Test
    fun `Gitee 解析出 apk 并跳过源码包`() {
        val info = UpdateChecker.parseGitee(GITEE_JSON)
        assertNotNull(info)
        info!!
        assertEquals("0.6.38", info.versionName)
        assertEquals("豆格 0.6.38", info.title)
        assertEquals("https://gitee.com/a/b/releases/download/v0.6.38/Douge-0.6.38.apk", info.downloadUrl)
        assertEquals(UpdateChecker.ReleaseInfo.Source.Gitee, info.source)
    }

    @Test
    fun `Gitee 的 size 为空时返回 null`() {
        val info = UpdateChecker.parseGitee(GITEE_JSON)
        assertNotNull(info)
        assertNull(info!!.sizeBytes)
        assertNull(info.sha256)
    }

    @Test
    fun `Gitee 没有 apk 资产时返回 null`() {
        val json = """
            {"tag_name":"v0.6.38","name":"豆格 0.6.38","body":"x",
             "assets":[{"name":"v0.6.38.zip","size":null,"browser_download_url":"https://gitee.com/a.zip"}]}
        """.trimIndent()
        assertNull(UpdateChecker.parseGitee(json))
    }

    // ---- GitHub 解析 ----

    @Test
    fun `GitHub 解析出大小和 digest`() {
        val info = UpdateChecker.parseGitHub(GITHUB_JSON)
        assertNotNull(info)
        info!!
        assertEquals("0.6.38", info.versionName)
        assertEquals(23_851_586L, info.sizeBytes)
        assertEquals(
            "86f8734c322f66ae07d1578e3f925e7098a231b53b1d01e745e726ab812e915e",
            info.sha256,
        )
        assertEquals(UpdateChecker.ReleaseInfo.Source.GitHub, info.source)
    }

    @Test
    fun `GitHub digest 格式不对时忽略`() {
        val json = GITHUB_JSON.replace(
            "sha256:86f8734c322f66ae07d1578e3f925e7098a231b53b1d01e745e726ab812e915e",
            "sha256:abc",
        )
        val info = UpdateChecker.parseGitHub(json)
        assertNotNull(info)
        assertNull(info!!.sha256)
    }

    @Test
    fun `Gitee 没有 digest 时从 notes 里取哈希`() {
        val json = """
            {"tag_name":"v0.6.38","name":"豆格 0.6.38",
             "body":"## 校验\nSHA-256 86f8734c322f66ae07d1578e3f925e7098a231b53b1d01e745e726ab812e915e",
             "assets":[{"name":"Douge-0.6.38.apk","browser_download_url":"https://gitee.com/x.apk"}]}
        """.trimIndent()
        val info = UpdateChecker.parseGitee(json)
        assertEquals(
            "86f8734c322f66ae07d1578e3f925e7098a231b53b1d01e745e726ab812e915e",
            info?.sha256,
        )
    }

    @Test
    fun `notes 里没有哈希时返回 null`() {
        assertNull(UpdateChecker.extractSha256("## 新增\n- 只是更新"))
        assertNull(UpdateChecker.extractSha256("SHA-256 abc"))
    }

    @Test
    fun `空 JSON 不会崩，返回 null`() {
        assertNull(UpdateChecker.parseGitee(""))
        assertNull(UpdateChecker.parseGitHub("{}"))
        assertNull(UpdateChecker.parseGitee("not json"))
    }

    private companion object {
        val GITEE_JSON = """
            {
              "tag_name": "v0.6.38",
              "name": "豆格 0.6.38",
              "body": "## 新增\n- 检查更新",
              "assets": [
                {
                  "name": "Douge-0.6.38.apk",
                  "size": null,
                  "browser_download_url": "https://gitee.com/a/b/releases/download/v0.6.38/Douge-0.6.38.apk"
                },
                {
                  "name": "v0.6.38.zip",
                  "size": null,
                  "browser_download_url": "https://gitee.com/a/b/archive/refs/tags/v0.6.38.zip"
                },
                {
                  "name": "v0.6.38.tar.gz",
                  "size": null,
                  "browser_download_url": "https://gitee.com/a/b/archive/refs/tags/v0.6.38.tar.gz"
                }
              ]
            }
        """.trimIndent()

        val GITHUB_JSON = """
            {
              "tag_name": "v0.6.38",
              "name": "豆格 0.6.38",
              "body": "## 新增\n- 检查更新",
              "assets": [
                {
                  "name": "Douge-0.6.38.apk",
                  "size": 23851586,
                  "digest": "sha256:86f8734c322f66ae07d1578e3f925e7098a231b53b1d01e745e726ab812e915e",
                  "browser_download_url": "https://github.com/a/b/releases/download/v0.6.38/Douge-0.6.38.apk"
                }
              ]
            }
        """.trimIndent()
    }
}
