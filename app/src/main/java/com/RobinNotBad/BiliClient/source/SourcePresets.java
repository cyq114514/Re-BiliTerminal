package com.RobinNotBad.BiliClient.source;

import com.RobinNotBad.BiliClient.source.model.SourceInfo;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Curated remote subscriptions. Nothing is downloaded or enabled just by opening the picker. */
public final class SourcePresets {
    private SourcePresets() {}

    static final class Preset {
        final String label;
        final String url;
        final Set<String> hosts;

        Preset(String label, String url, String hosts) {
            this.label = label;
            this.url = url;
            this.hosts = new HashSet<>(Arrays.asList(hosts.trim().split(" +")));
        }
    }

    private static final Preset[] PRESETS = {
            new Preset("MajoSissi 在线（默认源上游）", "https://raw.githubusercontent.com/MajoSissi/animeko-source/main/dist/online.json",
                    "jzsdm1.com dilidili.online fengchedonman.com xdmdy.cc akianime.cc agedm.org youknow.tv moefan.cc aafun.cc eacg1.com 1anime2026.me cyfz.vip pzlyw.com mwcy.net 11kt.net jibi.cc hc34567.com acg.pekolove.net huolangdm2.net mayi520.cc"+
                    " appmovie.click acgpost.com dmfengche.cc cctv5566.cc sclgvs.com yhdmya.com mitaodm.com qdm66.com jtdm.cc milimili.nl bgm.girigirilove.com m.baimaodm.com knvod.com libvio.site rebozj.pro hqvod.com haixingdmx.com 7sefun.top cycani.org dmmiku.com"+
                    " ikfan.com imandaow.com cn.kimivod.com lmm68.com mxdmp.com sisidm.com skr.skr2.cc ssrfun.com vdm5.com yinghua2.com zgacgn.com ani.girigirilove.com mgnacg.com tvtfun.net ios.mifun.org 605dm.com danmuhd.com didahd.pro 1anime2026.cc"),
            new Preset("ani-yuan（cxay666）", "https://raw.githubusercontent.com/cxay666/ani-yuan/main/ani-yuan.json",
                    "jzsdm1.com dilidili.online fengchedonman.com xdmdy.cc akianime.cc agedm.org youknow.tv moefan.cc aafun.cc eacg1.com 1anime2026.me cyfz.vip pzlyw.com mwcy.net 11kt.net jibi.cc hc34567.com acg.pekolove.net huolangdm2.net mayi520.cc"+
                    " appmovie.click acgpost.com dmfengche.cc cctv5566.cc sclgvs.com yhdmya.com mitaodm.com qdm66.com jtdm.cc milimili.nl bgm.girigirilove.com m.baimaodm.com knvod.com libvio.site rebozj.pro hqvod.com haixingdmx.com 7sefun.top"+
                    " "),
            new Preset("ani-sub（Nier4ever）", "https://raw.githubusercontent.com/Nier4ever/ani-sub/main/css.json",
                    "cycani.org akianime.cc anime.d1dm.xyz dmmiku.com ikfan.com imandaow.com cn.kimivod.com lmm68.com mxdmp.com sisidm.com skr.skr2.cc ssrfun.com vdm5.com yinghua2.com zgacgn.com"+
                    " "+
                    " "),
            new Preset("Animeko-Source（saber-yz）", "https://raw.githubusercontent.com/saber-yz/Animeko-Source/main/Animeko-SourceWeb.json",
                    "mxdm.xyz bgm.girigirilove.com eacg1.com gugu3.com ntdm8.com 5ao7.com dm.xifanacg.com dmdan8.com 2kdm.org 295yhw.com aowu.tv agedm.io mwcy.net skr.skr1.cc uzvod.com cndbjw.com gpjda.com tg126.com"+
                    " "+
                    " ")
    };

    public static String[] labels() {
        String[] result = new String[PRESETS.length];
        for (int i = 0; i < PRESETS.length; i++) result[i] = PRESETS[i].label;
        return result;
    }

    public static String urlAt(int index) {
        return PRESETS[index].url;
    }

    public static List<SourceInfo> compatible(int index, List<SourceInfo> parsed) {
        return compatible(PRESETS[index], parsed);
    }

    static List<SourceInfo> compatible(Preset preset, List<SourceInfo> parsed) {
        List<SourceInfo> result = new ArrayList<>();
        for (SourceInfo source : parsed) {
            String name = source.name.toLowerCase(Locale.ROOT);
            if (source.type == SourceType.ANIMEKO_SELECTOR && "2".equals(source.configVersion)
                    && !name.contains("里番") && !name.contains("hanime")
                    && preset.hosts.contains(host(source.baseUrl))) {
                result.add(source);
            }
        }
        return result;
    }

    private static String host(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            URI uri = new URI(url);
            String host = uri.getHost();
            if (host == null) return "";
            host = host.toLowerCase(Locale.ROOT);
            return host.startsWith("www.") ? host.substring(4) : host;
        } catch (java.net.URISyntaxException ignored) {
            return "";
        }
    }

    /** Preserve all existing objects, identifiers, order and preferences. */
    static List<SourceInfo> additions(List<SourceInfo> existing, List<SourceInfo> incoming) {
        Set<String> ids = new HashSet<>();
        Set<String> hosts = new HashSet<>();
        for (SourceInfo source : existing) {
            ids.add(source.id);
            hosts.add(host(source.baseUrl));
        }
        List<SourceInfo> result = new ArrayList<>();
        for (SourceInfo source : incoming) {
            String host = host(source.baseUrl);
            if (host.isEmpty() || source.id == null || source.id.isEmpty()
                    || ids.contains(source.id) || hosts.contains(host)) continue;
            ids.add(source.id);
            hosts.add(host);
            result.add(source);
        }
        return result;
    }
}
