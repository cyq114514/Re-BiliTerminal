package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.HashSet;
import java.util.Set;

/**
 * 更新源（GitHub 镜像）预设的格式契约。
 *
 * <p>镜像前缀会被直接拼在 github.com 链接前（{@link UpdateManager#applyMirror(String, String)}），
 * 因此每个预设都必须是带尾斜杠的 https:// 前缀；漏掉斜杠会拼出非法 URL，http 明文则会把
 * 更新流量暴露给中间人。公共镜像的生命周期很短，增删预设时这条测试保证不会把坏格式带进自动检查。
 */
@RunWith(RobolectricTestRunner.class)
public class UpdateMirrorPresetTest {

    @Test
    public void firstPresetIsDirectConnection() {
        assertEquals("", UpdateManager.MIRROR_PRESETS[0]);
    }

    @Test
    public void mirrorPresetsAreWellFormedAndUnique() {
        String[] presets = UpdateManager.MIRROR_PRESETS;
        Set<String> seen = new HashSet<>();
        for (String preset : presets) {
            assertTrue("镜像前缀不能为空（空串只允许出现在首位表示直连）",
                    preset.isEmpty() || preset.startsWith("https://"));
            if (!preset.isEmpty()) {
                assertTrue("镜像前缀必须以 / 结尾：" + preset, preset.endsWith("/"));
                assertFalse("镜像前缀不能有空白：" + preset, preset.trim().length() != preset.length());
            }
            assertTrue("镜像前缀重复：" + preset, seen.add(preset));
        }
    }

    @Test
    public void applyMirrorOnlyRewritesGitHubUrls() {
        String prefix = "https://gh-proxy.com/";
        assertEquals(prefix + "https://github.com/o/r/releases/latest/download/update.json",
                UpdateManager.applyMirror(prefix,
                        "https://github.com/o/r/releases/latest/download/update.json"));
        // api.github.com / 其他域不能被前缀重写（前缀代理只认 github.com 原始链接）
        assertEquals("https://api.github.com/repos/o/r/releases/latest",
                UpdateManager.applyMirror(prefix,
                        "https://api.github.com/repos/o/r/releases/latest"));
        assertEquals("https://example.com/file.apk",
                UpdateManager.applyMirror(prefix, "https://example.com/file.apk"));
    }

    @Test
    public void applyMirrorWithEmptyPrefixIsIdentity() {
        String url = "https://github.com/o/r/releases/latest/download/update.json";
        assertEquals(url, UpdateManager.applyMirror("", url));
        assertEquals(url, UpdateManager.applyMirror(null, url));
    }
}