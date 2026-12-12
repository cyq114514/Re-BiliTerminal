package com.RobinNotBad.BiliClient.activity.player;

import com.RobinNotBad.BiliClient.model.InteractionVideoData;
import com.RobinNotBad.BiliClient.model.InteractionVideoData.InteractionHiddenVar;
import com.RobinNotBad.BiliClient.model.InteractionVideoData.InteractionQuestion;

import java.util.ArrayList;

/** 仅保留本次播放的上一个手动选择点。由播放器主线程持有，不写入历史或服务器。 */
final class InteractionBacktrack {
    private Checkpoint lastChoice;

    static Checkpoint capture(long aid, long cid, long graphVersion, long positionMs,
                              InteractionVideoData data, InteractionQuestion question) {
        if (aid <= 0 || cid <= 0 || graphVersion <= 0 || data == null || data.noBacktracking != 0
                || question == null || question.type == 0) return null;
        return new Checkpoint(aid, cid, graphVersion, positionMs, data, question);
    }

    /** 自动跳转不覆盖上一个手动选择；作者禁止回溯时清掉历史。 */
    void record(Checkpoint choice, InteractionVideoData destination) {
        if (destination != null && destination.noBacktracking != 0) {
            clear();
        } else if (choice != null) {
            lastChoice = choice;
        }
    }

    Checkpoint available(long aid, long graphVersion, InteractionVideoData current) {
        Checkpoint choice = lastChoice;
        return current != null && current.noBacktracking == 0 && choice != null
                && choice.aid == aid && choice.graphVersion == graphVersion ? choice : null;
    }

    void consume(Checkpoint choice) {
        if (lastChoice == choice) clear();
    }

    void clear() {
        lastChoice = null;
    }

    static final class Checkpoint {
        final long aid, cid, graphVersion, positionMs;
        final InteractionQuestion question;
        private final InteractionVideoData saved;

        private Checkpoint(long aid, long cid, long graphVersion, long positionMs,
                           InteractionVideoData data, InteractionQuestion question) {
            this.aid = aid;
            this.cid = cid;
            this.graphVersion = graphVersion;
            this.positionMs = Math.max(0L, positionMs);
            this.question = question;
            this.saved = copyState(data);
        }

        InteractionVideoData restore() {
            return copyState(saved);
        }
    }

    private static InteractionVideoData copyState(InteractionVideoData source) {
        InteractionVideoData data = new InteractionVideoData();
        data.title = source.title;
        data.edgeId = source.edgeId;
        // 剧情描述/选项是只读的；会被 native_action 改写的变量必须深拷贝。
        data.storyList = source.storyList;
        data.edges = source.edges;
        data.preload = source.preload;
        data.isLeaf = source.isLeaf;
        data.noTutorial = source.noTutorial;
        data.noBacktracking = source.noBacktracking;
        data.noEvaluation = source.noEvaluation;
        if (source.hiddenVars != null) {
            data.hiddenVars = new ArrayList<>(source.hiddenVars.size());
            for (InteractionHiddenVar original : source.hiddenVars) {
                InteractionHiddenVar var = new InteractionHiddenVar();
                var.id = original.id;
                var.idV2 = original.idV2;
                var.name = original.name;
                var.value = original.value;
                var.type = original.type;
                var.isShow = original.isShow;
                var.skipOverwrite = original.skipOverwrite;
                data.hiddenVars.add(var);
            }
        }
        return data;
    }
}
