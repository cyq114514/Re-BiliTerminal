package com.RobinNotBad.BiliClient.source;

import com.RobinNotBad.BiliClient.source.model.SourceInfo;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class SourcePresetsTest {
    private static SourceInfo source(String id, String url) {
        SourceInfo row = new SourceInfo();
        row.id = id;
        row.name = id;
        row.baseUrl = url;
        row.configVersion = "2";
        row.type = SourceType.ANIMEKO_SELECTOR;
        return row;
    }

    @Test public void supportedPresetRowsMustMatchReviewedExactHostAndVersion() {
        SourcePresets.Preset preset = new SourcePresets.Preset("fixture", "https://feed.example/", "reviewed.example");
        SourceInfo accepted = source("one", "https://www.reviewed.example/");
        SourceInfo sibling = source("two", "https://sub.reviewed.example/");
        SourceInfo suffix = source("three", "https://reviewed.example.invalid/");
        SourceInfo ipv6 = source("four", "https://[::1]/");
        SourceInfo unsupportedVersion = source("old", "https://reviewed.example/");
        unsupportedVersion.configVersion = "1";
        SourceInfo unsupportedType = source("api", "https://reviewed.example/");
        unsupportedType.type = SourceType.ANIMEKO_JSON_API;
        List<SourceInfo> picked = SourcePresets.compatible(preset,
                Arrays.asList(accepted, sibling, suffix, ipv6, unsupportedVersion, unsupportedType));
        assertEquals(1, picked.size());
        assertSame(accepted, picked.get(0));
    }

    @Test public void duplicateHostOrIdDoesNotOverwriteUserState() {
        SourceInfo existing = source("local", "https://www.reviewed.example/");
        existing.enabled = false;
        existing.tier = 8;
        SourceInfo sameHost = source("alias", "http://reviewed.example/");
        SourceInfo sameId = source("local", "https://different.example/");
        SourceInfo fresh = source("fresh", "https://new.example/");
        SourceInfo freshAlias = source("also-new", "https://www.new.example/");
        List<SourceInfo> additions = SourcePresets.additions(Collections.singletonList(existing),
                Arrays.asList(sameHost, sameId, fresh, freshAlias, source("bad", "invalid")));
        assertEquals(Collections.singletonList(fresh), additions);
        assertFalse(existing.enabled);
        assertEquals(8, existing.tier);
        assertTrue(SourcePresets.additions(Arrays.asList(existing, fresh), additions).isEmpty());
    }

    @Test public void presetsUseThePublishersDirectHttpsLocations() {
        assertEquals(4, SourcePresets.labels().length);
        String[] origins = new String[4];
        for (int i = 0; i < origins.length; i++) origins[i] = SourcePresets.urlAt(i);
        assertArrayEquals(new String[]{
                "https://raw.githubusercontent.com/MajoSissi/animeko-source/main/dist/online.json",
                "https://raw.githubusercontent.com/cxay666/ani-yuan/main/ani-yuan.json",
                "https://raw.githubusercontent.com/Nier4ever/ani-sub/main/css.json",
                "https://raw.githubusercontent.com/saber-yz/Animeko-Source/main/Animeko-SourceWeb.json"}, origins);
    }
}
