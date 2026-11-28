package com.RobinNotBad.BiliClient.model;

import org.json.JSONArray;
import org.json.JSONObject;

public class PrivateMessage {

    public JSONObject content = new JSONObject();

    public JSONArray content_array = new JSONArray();
    public int type = 0;
    public long timestamp = 0;
    public long uid = 0;
    public String name = "";
    public long msgId = 0;
    public long msgSeqno = 0;
    public int msg_source = 0;
    /** 消息状态：0 正常；1 被发送者撤回（内容仍会返回，由客户端隐藏）；2 被系统撤回 */
    public int msgStatus = 0;
    /** 仅 msg_type=5（撤回事件）有值：被撤回消息的 msg_key，content 即该值（纯数字串） */
    public long retractTargetKey = 0;

    public static final int TYPE_TEXT = 1;
    public static final int TYPE_VIDEO = 7;
    public static final int TYPE_PIC = 2;
    public static final int TYPE_RETRACT = 5;
    public static final int TYPE_FACE = 6;
    public static final int TYPE_NOMAL_CARD = 10;
    public static final int TYPE_PIC_CARD = 13;
    public static final int TYPE_TEXT_WITH_VIDEO = 16;
    public static final int TYPE_SYSTEM = 18;

    public PrivateMessage(long uid, int type, JSONObject content, long timestamp, String name, long msgId, long msgSeqno) {
        this.uid = uid;
        this.type = type;
        this.content = content;
        this.timestamp = timestamp;
        this.name = name;
        this.msgId = msgId;
        this.msgSeqno = msgSeqno;
    }

    public PrivateMessage() {
    }
}
