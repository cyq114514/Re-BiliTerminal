package com.RobinNotBad.BiliClient.activity;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.util.MsgUtil;

public class GetIntentActivity extends Activity {
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent intent = getIntent();
        String type = intent.getStringExtra("type");

        if (type != null) switch (intent.getStringExtra("type")) {
            case "video_av":
                BiliTerminal.jumpToVideo(this, intent.getLongExtra("content", 0));
                break;
            case "video_bv":
                BiliTerminal.jumpToVideo(this, intent.getStringExtra("content"));
                break;
            case "article":
                BiliTerminal.jumpToArticle(this, intent.getLongExtra("content", 0));
                break;
            case "user":
                BiliTerminal.jumpToUser(this, intent.getLongExtra("content", 0));
                break;
            default:
                MsgUtil.showMsgLong("不支持打开：" + type);
                break;
        }

        Uri uri = intent.getData();
        if (uri == null && Intent.ACTION_SEND.equals(intent.getAction())) {
            //从别的应用分享过来的纯文本：抠出第一个链接再走统一解析
            CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            String url = com.RobinNotBad.BiliClient.util.LinkUrlUtil.extractUrl(shared != null ? shared.toString() : null);
            if (url != null) {
                com.RobinNotBad.BiliClient.util.LinkUrlUtil.handleWebURL(this, url);
            } else {
                MsgUtil.showMsgLong("没有找到可以打开的链接");
            }
            finish();
            return;
        }
        if (uri != null) {
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.US);
            //浏览器点开的网页链接（http/https）交给统一解析器：它认得 b23 短链、BV/AV、专栏、
            //空间、番剧，此前这里只处理 bilibili:// 的 video/article，网页链接一律「不支持打开」
            if ("http".equals(scheme) || "https".equals(scheme)) {
                com.RobinNotBad.BiliClient.util.LinkUrlUtil.handleWebURL(this, uri.toString());
                finish();
                return;
            }
            String host = uri.getHost();

            //外部链接不可信：host 可能为 null（例如 bilibili: 这种无 host 的深链），
            //pathSegment 也可能不是数字，这里直接崩会把整个链接入口炸掉
            try {
                if (host == null) {
                    MsgUtil.showMsgLong("不支持打开：" + uri);
                } else switch (host) {
                    case "video":
                        BiliTerminal.jumpToVideo(this, Long.parseLong(uri.getLastPathSegment()));
                        break;
                    case "article":
                        BiliTerminal.jumpToArticle(this, Long.parseLong(uri.getLastPathSegment()));
                        break;
                    case "music":
                        java.util.List<String> segs = uri.getPathSegments();
                        if (segs.size() >= 2 && "detail".equals(segs.get(0))) {
                            com.RobinNotBad.BiliClient.util.TerminalContext.getInstance()
                                    .enterAudioPage(this, Long.parseLong(segs.get(1)));
                        } else {
                            MsgUtil.showMsgLong("不支持打开：" + uri);
                        }
                        break;
                    default:
                        MsgUtil.showMsgLong("不支持打开：" + host);
                        break;
                }
            } catch (NumberFormatException e) {
                MsgUtil.showMsgLong("链接格式不支持：" + uri);
            }
        }

        finish();
    }
}
