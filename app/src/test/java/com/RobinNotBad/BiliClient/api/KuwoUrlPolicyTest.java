package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.*;

import org.junit.Test;
import org.robolectric.util.ReflectionHelpers;

import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

public class KuwoUrlPolicyTest {
    @Test public void downloadUrlRequiresTrustedKuwoHttpsOriginAndRejectsUserinfoNumericAliases() {
        assertEquals("https://cdn.kuwo.cn/a.mp3",
                KuwoApi.safeStreamUrl("http://cdn.kuwo.cn/a.mp3").toString());
        assertEquals("https://kuwo.cn/a.mp3",
                KuwoApi.safeStreamUrl("https://kuwo.cn/a.mp3").toString());

        assertNull("user:pass@ is never allowed", KuwoApi.safeStreamUrl("https://user:pass@cdn.kuwo.cn/a.mp3"));
        assertNull("user@ is never allowed", KuwoApi.safeStreamUrl("https://user@cdn.kuwo.cn/a.mp3"));
        assertNull("empty username @ is never allowed", KuwoApi.safeStreamUrl("https://@cdn.kuwo.cn/a.mp3"));
        assertNull("host confusion via userinfo", KuwoApi.safeStreamUrl("https://cdn.kuwo.cn@evil.example/a.mp3"));
        assertNull("untrusted public host must be rejected as initial origin",
                KuwoApi.safeStreamUrl("https://public-cdn.example.com/a.mp3"));
        assertNull("untrusted cn host must be rejected", KuwoApi.safeStreamUrl("https://cdn.other-domain.com.cn/a.mp3"));
        assertNull("lookalike suffix rejected", KuwoApi.safeStreamUrl("https://evilkuwo.cn/a.mp3"));
        assertNull("subdomain lookalike rejected", KuwoApi.safeStreamUrl("https://kuwo.cn.evil.com/a.mp3"));
        assertNull("numeric alias host rejected", KuwoApi.safeStreamUrl("https://2130706433/a.mp3"));
        assertNull("octal IPv4 alias rejected", KuwoApi.safeStreamUrl("https://0177.0.0.1/a.mp3"));
        assertNull("short IPv4 alias rejected", KuwoApi.safeStreamUrl("https://127.1/a.mp3"));
        assertNull("hex IPv4 alias rejected", KuwoApi.safeStreamUrl("https://0x7f000001/a.mp3"));
        assertNull("IPv6 literal rejected", KuwoApi.safeStreamUrl("https://[::1]/a.mp3"));
        assertNull("loopback rejected", KuwoApi.safeStreamUrl("https://127.0.0.1/a.mp3"));
        assertNull("private LAN rejected", KuwoApi.safeStreamUrl("https://192.168.1.5/a.mp3"));
        assertNull("link-local metadata rejected", KuwoApi.safeStreamUrl("https://169.254.169.254/latest/meta-data"));
        assertNull("non-standard port rejected", KuwoApi.safeStreamUrl("https://cdn.kuwo.cn:8443/a.mp3"));
        assertNull("backslash URL rejected", KuwoApi.safeStreamUrl("https://cdn.kuwo.cn\\@evil.example/a.mp3"));
        assertNull("control chars rejected", KuwoApi.safeStreamUrl("https://cdn.kuwo.cn/a\n.mp3"));
        assertNull("non-http scheme rejected", KuwoApi.safeStreamUrl("ftp://cdn.kuwo.cn/a.mp3"));
        assertNull("file scheme rejected", KuwoApi.safeStreamUrl("file:///sdcard/a.mp3"));
        assertNull("protocol relative rejected", KuwoApi.safeStreamUrl("//cdn.kuwo.cn/a.mp3"));
    }

    @Test public void redirectPolicyRequiresTrustedKuwoOriginAndBlocksUnsafeHops() {
        HttpUrl origin = HttpUrl.parse("https://cdn1.kuwo.cn/a/song.mp3");
        assertNotNull(KuwoApi.safeStreamRedirect(origin, "https://cdn2.kuwo.cn/a/next.mp3"));
        assertNotNull(KuwoApi.safeStreamRedirect(origin, "https://kuwo.cn/b"));
        assertNotNull(KuwoApi.safeStreamRedirect(origin, "/relative.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(origin, "http://cdn1.kuwo.cn/a.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(origin, "//cdn2.kuwo.cn:80/a.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(origin, "https://evil.example/a.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(origin, "https://kuwo.cn.evil.com/a.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(origin, "https://evilkuwo.cn/a.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(origin, "https://127.0.0.1/a.mp3"));
        assertNull("redirect with userinfo rejected",
                KuwoApi.safeStreamRedirect(origin, "https://user@cdn2.kuwo.cn/x.mp3"));
        assertNull("redirect with empty userinfo rejected",
                KuwoApi.safeStreamRedirect(origin, "https://@cdn2.kuwo.cn/x.mp3"));
        assertNull("redirect non-standard port rejected",
                KuwoApi.safeStreamRedirect(origin, "https://cdn2.kuwo.cn:8443/x.mp3"));
        assertNull("redirect numeric alias rejected",
                KuwoApi.safeStreamRedirect(origin, "https://2130706433/x.mp3"));

        // 可信初始 origin 不能是外部注册域，即使目标仅跳到其同父域子域
        HttpUrl untrustedOrigin = HttpUrl.parse("https://a.cdn.co.uk/song.mp3");
        assertNull("untrusted origin is not a trusted initial origin",
                KuwoApi.safeStreamRedirect(untrustedOrigin, "https://b.cdn.co.uk/x.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(untrustedOrigin, "https://kuwo.cn/x.mp3"));
        assertNull(KuwoApi.safeStreamRedirect(HttpUrl.parse("https://evil.example/a"),
                "https://cdn.kuwo.cn/x.mp3"));
    }

    @Test public void trustedHostPolicyAcceptsOnlyKuwoDnsNames() {
        assertTrue(KuwoApi.isSafePublicCdnHost("cdn.kuwo.cn"));
        assertTrue(KuwoApi.isSafePublicCdnHost("kuwo.cn"));
        assertTrue(KuwoApi.isSafePublicCdnHost("a1.b2.cdn.kuwo.cn"));
        assertFalse("external public domain is not a trusted initial origin",
                KuwoApi.isSafePublicCdnHost("public-cdn.example.com"));
        assertFalse(KuwoApi.isSafePublicCdnHost("evilkuwo.cn"));
        assertFalse(KuwoApi.isSafePublicCdnHost("kuwo.cn.evil.com"));
        assertFalse(KuwoApi.isSafePublicCdnHost("100.64.0.1"));
        assertFalse(KuwoApi.isSafePublicCdnHost("172.15.255.254"));
        assertFalse(KuwoApi.isSafePublicCdnHost("2130706433"));
        assertFalse(KuwoApi.isSafePublicCdnHost("0177.0.0.1"));
    }

    @Test public void defaultClientInstallsNoProxyAndActualAddressDnsGuard() {
        OkHttpClient previous = ReflectionHelpers.getStaticField(KuwoApi.class, "sClient");
        try {
            ReflectionHelpers.setStaticField(KuwoApi.class, "sClient", null);
            OkHttpClient client = KuwoApi.httpClient();
            assertEquals("Kuwo client must never route through a system/HTTP proxy",
                    Proxy.NO_PROXY, client.proxy());
            assertFalse("Kuwo client must disable automatic redirects", client.followRedirects());
            assertFalse(client.followSslRedirects());
            String dnsClass = client.dns().getClass().getName();
            assertTrue("Kuwo client must validate actual resolved addresses, was " + dnsClass,
                    dnsClass.contains("PublicAddressDns"));
        } finally {
            ReflectionHelpers.setStaticField(KuwoApi.class, "sClient", previous);
        }
    }

    @Test public void publicAddressDnsRejectsSyntheticPrivateAndNonPublicResolutionResults() throws Exception {
        final List<InetAddress> publicAddresses = Collections.singletonList(
                InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34}));
        KuwoApi.PublicAddressDns publicDns = new KuwoApi.PublicAddressDns(new Dns() {
            @Override public List<InetAddress> lookup(String hostname) {
                return publicAddresses;
            }
        });
        assertEquals(publicAddresses, publicDns.lookup("cdn.kuwo.cn"));

        String[] blockedV4 = {"127.0.0.1", "10.0.0.5", "172.16.0.1", "192.168.1.5",
                "169.254.169.254", "100.64.0.1", "0.0.0.0", "224.0.0.1",
                "198.18.0.1", "192.0.2.10", "198.51.100.7", "203.0.113.9", "255.255.255.255"};
        for (final String ip : blockedV4) {
            assertDnsBlocked(InetAddress.getByName(ip), ip);
        }
        String[] blockedV6 = {"::1", "::", "fe80::1", "fc00::1", "fd12:3456::1", "ff02::1",
                "2001:db8::1", "::ffff:127.0.0.1", "::ffff:10.0.0.1", "::ffff:169.254.169.254"};
        for (final String ip : blockedV6) {
            assertDnsBlocked(InetAddress.getByName(ip), ip);
        }
        final List<InetAddress> publicV6 = Collections.singletonList(
                InetAddress.getByName("2001:4860:4860::8888"));
        assertEquals(publicV6, new KuwoApi.PublicAddressDns(new Dns() {
            @Override public List<InetAddress> lookup(String hostname) {
                return publicV6;
            }
        }).lookup("cdn.kuwo.cn"));
        // 结果列表混合公网与私网时也必须整体拒绝
        final List<InetAddress> mixed = java.util.Arrays.asList(
                InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34}),
                InetAddress.getByName("127.0.0.1"));
        try {
            new KuwoApi.PublicAddressDns(new Dns() {
                @Override public List<InetAddress> lookup(String hostname) {
                    return mixed;
                }
            }).lookup("cdn.kuwo.cn");
            fail("mixed public/private DNS answer must be rejected");
        } catch (UnknownHostException expected) {
        }
        // 非可信主机名不应触发解析
        final AtomicBoolean resolved = new AtomicBoolean(false);
        try {
            new KuwoApi.PublicAddressDns(new Dns() {
                @Override public List<InetAddress> lookup(String hostname) {
                    resolved.set(true);
                    return publicAddresses;
                }
            }).lookup("public-cdn.example.com");
            fail("untrusted host must not be resolved");
        } catch (UnknownHostException expected) {
        }
        assertFalse("untrusted host must be rejected before DNS lookup", resolved.get());
    }

    private static void assertDnsBlocked(final InetAddress address, String label) {
        try {
            new KuwoApi.PublicAddressDns(new Dns() {
                @Override public List<InetAddress> lookup(String hostname) {
                    return Collections.singletonList(address);
                }
            }).lookup("cdn.kuwo.cn");
            fail("non-public address must be rejected: " + label);
        } catch (UnknownHostException expected) {
        }
    }
}
