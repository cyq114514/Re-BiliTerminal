package com.RobinNotBad.BiliClient.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.Parcel;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 静音起播标记的写入语义（2026-12-05 复审 P1）。
 *
 * <p>原来详情页写的是「只在需要静音时置 true」，从不复位。而 {@code playerData} 是详情页
 * 复用的字段（只建一次），于是「点静音播放 → 返回 → 在同一页点普通播放」第二次仍然带着
 * true，被莫名其妙静音。这里把复位语义钉死：{@code applyMuteRequest} 必须无条件赋值。
 *
 * <p>这类缺陷在 JVM 里就能钉住——它只是两个布尔值的组合，不需要真机、不需要播放器。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class PlayerDataMuteOnStartTest {

    @Test
    public void reusedDataResetsStaleMuteFlag() {
        PlayerData data = new PlayerData();
        //上一次「静音播放」留下的脏值
        data.muteOnStart = true;

        //这一次是普通播放，且没开「默认静音」
        data.applyMuteRequest(false, false);

        assertFalse("复用同一个 PlayerData 时，普通播放必须把上次的静音标记复位", data.muteOnStart);
    }

    @Test
    public void explicitMuteRequestSetsFlag() {
        PlayerData data = new PlayerData();
        data.applyMuteRequest(true, false);
        assertTrue("点了「静音播放」必须静音", data.muteOnStart);
    }

    @Test
    public void defaultMuteSettingSetsFlag() {
        PlayerData data = new PlayerData();
        data.applyMuteRequest(false, true);
        assertTrue("设置里开了「默认静音」必须静音", data.muteOnStart);
    }

    @Test
    public void defaultMuteSettingCanBeOverriddenPerPlay() {
        PlayerData data = new PlayerData();
        data.muteOnStart = true;
        //两个都为 false：即使上一轮是「默认静音」带来的 true，也要复位
        data.applyMuteRequest(false, false);
        assertFalse("默认静音是每次播放重新计算的，不能靠上一轮的结果", data.muteOnStart);
    }

    @Test
    public void parcelRoundTripKeepsMuteFlag() {
        PlayerData data = new PlayerData();
        data.title = "标题";
        data.muteOnStart = true;
        data.requestedQn = 32;
        data.actualQn = 16;

        Parcel parcel = Parcel.obtain();
        try {
            data.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            PlayerData copy = PlayerData.CREATOR.createFromParcel(parcel);
            assertEquals(32, copy.requestedQn);
            assertEquals(16, copy.actualQn);
            assertTrue("静音标记必须随 Parcelable 传递（字段追加在末尾且读写同序）", copy.muteOnStart);
        } finally {
            parcel.recycle();
        }
    }
}
