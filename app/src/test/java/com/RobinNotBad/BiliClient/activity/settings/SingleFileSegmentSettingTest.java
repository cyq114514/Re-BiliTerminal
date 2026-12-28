package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** 实验室「长视频分段加载（非 DASH）」开关存在、默认打开，且已接入单文件播放路径。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SingleFileSegmentSettingTest {

    @Test
    public void laboratoryExposesSingleFileSegmentSwitchEnabledByDefault() {
        Context context = ApplicationProvider.getApplicationContext();
        List<SettingSection> sections = SettingLaboratoryActivity.buildSections(context);
        SettingSection target = null;
        boolean insidePlayerSection = false;
        for (SettingSection section : sections) {
            if ("title".equals(section.type)) {
                insidePlayerSection = "播放器".equals(section.name);
                continue;
            }
            if (SharedPreferencesUtil.SINGLE_FILE_SEGMENT_LOAD.equals(section.id)) {
                target = section;
                assertTrue("开关应位于播放器分组内", insidePlayerSection);
            }
        }
        assertNotNull("实验室应包含长视频分段加载开关", target);
        assertEquals("switch", target.type);
        assertEquals("true", target.defaultValue);
        assertTrue("名称应写明非 DASH 长视频", target.name.contains("长视频") && target.name.contains("DASH"));
        assertTrue("说明应写明关闭后的行为", target.desc.contains("关闭"));
        assertTrue("说明应写明分段预取效果", target.desc.contains("分段"));
    }

    @Test
    public void playerWiresSegmentProxyOnlyForSingleFileAndCleansUp() {
        String activity = readSource("activity/player/PlayerActivity.java");
        assertTrue("播放器应调用分段代理启动方法",
                activity.contains("startSingleFileSegmentProxy(ijkPlayer, playUrl)"));
        assertTrue("应经 SingleFileSegmentProxy.open 传入主地址与候选地址",
                activity.contains("SingleFileSegmentProxy.open(playUrl, videoCandidates"));
        assertTrue("应读取实验室开关", activity.contains("IjkBackend.singleFileSegmentLoad()"));
        assertTrue("应只在非 DASH 单文件路径启用",
                activity.contains("dashAudio == null && indexedDash == null"));
        assertTrue("回收播放器时应关闭代理并释放临时文件",
                activity.contains("singleFileSegmentProxy.close()"));

        String proxy = readSource("service/SingleFileSegmentProxy.java");
        assertTrue("分段代理应只监听本地回环地址",
                proxy.contains("InetAddress.getByName(\"127.0.0.1\")"));
        assertTrue("应对分段做 LRU 缓存限制", proxy.contains("trimCacheLocked"));
        assertTrue("应优先预取文件尾分段", proxy.contains("tailChunk"));
        assertTrue("上游不支持 Range 时应回退透传", proxy.contains("passthrough"));
    }

    private static String readSource(String relPath) {
        String full = "src/main/java/com/RobinNotBad/BiliClient/" + relPath;
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            File direct = new File(dir, full);
            File underApp = new File(dir, "app/" + full);
            File found = direct.isFile() ? direct : (underApp.isFile() ? underApp : null);
            if (found != null) {
                try {
                    return new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    fail("读取源码失败：" + found + " -> " + e);
                }
            }
            dir = dir.getParentFile();
        }
        fail("找不到源码文件：" + relPath + "，user.dir=" + System.getProperty("user.dir"));
        return "";
    }
}
