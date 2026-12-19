package com.RobinNotBad.BiliClient.source.play;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.source.SourceListActivity;
import com.RobinNotBad.BiliClient.source.SourceChannelHealth;
import com.RobinNotBad.BiliClient.source.SourceManager;
import com.RobinNotBad.BiliClient.source.model.*;
import com.RobinNotBad.BiliClient.source.resolve.WebViewSniffer;
import com.RobinNotBad.BiliClient.source.play.EpisodeAttemptQueue.Failure;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** API 28 only. Supply HTTPS document bytes at the WebView boundary without any TLS override.
 * The real WebView executes the script and the production client must intercept its XHR. */
final class RuntimePageFixture {
    private final Instrumentation inst;
    private final SourceInfo info;
    private final SourceSubject show;
    private final String root, scope;
    private final AtomicInteger created = new AtomicInteger(), removed = new AtomicInteger();
    private final AtomicInteger requests = new AtomicInteger(), unexpected = new AtomicInteger();
    private final CountDownLatch cancelling = new CountDownLatch(1);
    private final ArrayBlockingQueue<String> results = new ArrayBlockingQueue<>(8);

    RuntimePageFixture(Instrumentation inst, SourceInfo info, SourceSubject show, String root, String scope) {
        this.inst = inst;
        this.info = info;
        this.show = show;
        this.root = root;
        this.scope = scope;
    }

    static byte[] html(String path) {
        String script = "/empty".equals(path) ? "" :
                "<script>setTimeout(function(){var x=new XMLHttpRequest();" +
                "x.open('GET',String.fromCharCode(47,109,97,115,116,101,114,46,109,51,117,56),true);" +
                "x.send();}," + ("/cancel".equals(path) ? 3000 : 100) + ");</script>";
        return ("<!doctype html><body>Owned page" + script + "</body>").getBytes(StandardCharsets.UTF_8);
    }

    void attach(Activity activity) {
        inst.runOnMainSync(() -> {
            ViewGroup content = activity.findViewById(android.R.id.content);
            content.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
                public void onChildViewRemoved(View parent, View child) {
                    if (child instanceof WebView) removed.incrementAndGet();
                }
                public void onChildViewAdded(View parent, View child) {
                    if (!(child instanceof WebView)) return;
                    created.incrementAndGet();
                    WebView web = (WebView) child;
                    WebViewClient production = web.getWebViewClient();
                    web.setWebViewClient(new WebViewClient() {
                        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                            String url = req.getUrl().toString();
                            WebResourceResponse hit = production.shouldInterceptRequest(v, req);
                            if (req.isForMainFrame() && hit == null && (url.equals(root + "/runtime")
                                    || url.equals(root + "/empty") || url.equals(root + "/cancel"))) {
                                return new WebResourceResponse("text/html", "UTF-8",
                                        new ByteArrayInputStream(html(req.getUrl().getPath())));
                            }
                            if (url.equals(root + "/master.m3u8") && hit != null && "GET".equals(req.getMethod())) {
                                requests.incrementAndGet();
                                return hit;
                            }
                            if (!url.equals(root + "/favicon.ico")) unexpected.incrementAndGet();
                            return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
                        }
                        @Override public void onPageFinished(WebView v, String url) {
                            production.onPageFinished(v, url);
                            if (url.equals(root + "/cancel")) cancelling.countDown();
                        }
                    });
                }
            });
        });
    }

    private void attempt(Activity owner, String path, Failure expected) throws Exception {
        SourceChannel line = new SourceChannel(info.id + path, "Fixture", 0, info.id);
        SourceEpisode ep = new SourceEpisode();
        ep.sourceId = info.id;
        ep.channelId = line.id;
        ep.pageUrl = root + path;
        ep.sort = 1;
        line.episodes.add(ep);
        inst.runOnMainSync(() -> ThirdPartyPlayback.start(owner, info, show,
                Collections.singletonList(line), 0, ep, scope, false, 0, new ThirdPartyPlayback.Callback() {
                    public void onStatus(String text) {}
                    public void onStarted() { results.add("unexpected handoff"); }
                    public void onFailed(String reason) { results.add(reason); }
                }));
        if (expected == null) {
            if (!cancelling.await(12, TimeUnit.SECONDS)) throw new AssertionError("cancel page never loaded");
            inst.runOnMainSync(() -> ThirdPartyPlayback.cancel(owner));
        } else if (!expected.label.equals(results.poll(28, TimeUnit.SECONDS))) {
            throw new AssertionError("expected " + expected.name());
        }
        if (created.get() != removed.get()) throw new AssertionError("WebView still attached");
        if (SourceChannelHealth.get().isBlocked(line.id)) throw new AssertionError("unexpected cooldown");
    }

    boolean preflight(Instrumentation.ActivityMonitor monitor) throws Exception {
        SourceManager manager = SourceManager.get();
        if (!manager.sniffEnabled()) throw new AssertionError("expected webpage parsing on by default");
        Activity settings = inst.startActivitySync(new Intent(inst.getTargetContext(), SourceListActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            attach(settings);
            inst.runOnMainSync(() -> settings.findViewById(R.id.btnSniff).performClick());
            if (manager.sniffEnabled()) throw new AssertionError("explicit opt-out unavailable");
            attempt(settings, "/runtime", Failure.WEB_DISABLED);
            attempt(settings, "/runtime", Failure.WEB_DISABLED);
            if (created.get() != 0) throw new AssertionError("WebView despite explicit opt-out");
            inst.runOnMainSync(() -> settings.findViewById(R.id.btnSniff).performClick());
            if (!manager.sniffEnabled()) throw new AssertionError("opt-in unavailable");
            if (!WebViewSniffer.available()) {
                attempt(settings, "/runtime", Failure.WEB_UNAVAILABLE);
                if (created.get() != 0 || monitor.getHits() != 0) throw new AssertionError("unavailable handoff");
                return false;
            }
            attempt(settings, "/forbidden", Failure.DENIED);
            for (int code : new int[]{404, 410}) {
                SourceMedia cached = new SourceMedia();
                cached.mediaUrl = root + "/expired.m3u8?" + code;
                cached.mimeType = "application/vnd.apple.mpegurl";
                manager.putMedia(info.id, root + "/missing" + code, cached);
                attempt(settings, "/missing" + code, Failure.NOT_FOUND);
            }
            attempt(settings, "/html.m3u8", Failure.INVALID_MANIFEST);
            if (created.get() != 0) throw new AssertionError("WebView on rejection or direct media");
            attempt(settings, "/cancel", null);
            attempt(settings, "/empty", Failure.WEB_EMPTY);
            if (requests.get() != 0 || created.get() != 2 || monitor.getHits() != 0)
                throw new AssertionError("unexpected media before retry");
            return true;
        } finally {
            inst.runOnMainSync(settings::finish);
            inst.waitForIdleSync();
        }
    }

    void assertHandoff(Instrumentation.ActivityMonitor monitor) {
        if (created.get() != 3 || removed.get() != 3 || requests.get() != 1
                || unexpected.get() != 0 || !results.isEmpty() || monitor.getHits() != 1)
            throw new AssertionError("web counts " + created + "/" + removed + "/" + requests
                    + "/" + unexpected + "/" + monitor.getHits());
    }
}
