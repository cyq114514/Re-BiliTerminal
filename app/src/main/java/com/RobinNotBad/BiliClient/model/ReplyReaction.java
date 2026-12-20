package com.RobinNotBad.BiliClient.model;

/** A comment has at most one reaction for the signed-in account. */
public enum ReplyReaction {
    NONE, LIKE, DISLIKE;

    public static ReplyReaction fromServerAction(int action) {
        if (action == 1) return LIKE;
        if (action == 2) return DISLIKE;
        return NONE;
    }

    public static ReplyReaction fromFlags(boolean liked, boolean disliked) {
        return liked ? LIKE : (disliked ? DISLIKE : NONE);
    }

    /** The selected endpoint receives 0 when its reaction is already active, or 1 to set it. */
    public int actionFor(ReplyReaction button) {
        if (button == NONE) throw new IllegalArgumentException("Not a vote button");
        return this == button ? 0 : 1;
    }

    public String endpointPath() {
        if (this == LIKE) return "/x/v2/reply/action";
        if (this == DISLIKE) return "/x/v2/reply/hate";
        throw new IllegalArgumentException("Not a vote button");
    }

    public ReplyReaction afterSuccess(ReplyReaction button, int action) {
        if (button == NONE || (action != 0 && action != 1))
            throw new IllegalArgumentException("Invalid reaction");
        return action == 1 ? button : (this == button ? NONE : this);
    }

    public int likeCountAfter(ReplyReaction next, int oldCount) {
        long count = Math.max(0, oldCount);
        if (this == LIKE && next != LIKE) count--;
        if (this != LIKE && next == LIKE) count++;
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, count));
    }
}
