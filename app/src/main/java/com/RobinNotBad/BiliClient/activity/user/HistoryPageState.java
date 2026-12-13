package com.RobinNotBad.BiliClient.activity.user;

import com.RobinNotBad.BiliClient.model.ApiResult;

/** 主线程持有；下拉刷新可覆盖旧的翻页请求，但同种请求不叠发。 */
final class HistoryPageState {
    static final class Request {
        final boolean refresh;
        final ApiResult cursor;

        Request(boolean refresh, ApiResult cursor) {
            this.refresh = refresh;
            this.cursor = cursor;
        }
    }

    private ApiResult cursor = new ApiResult();
    private Request active;

    long currentTimestamp() {
        return cursor.timestamp;
    }

    Request begin(boolean refresh) {
        if (active != null && (!refresh || active.refresh)) return null;
        active = new Request(refresh, refresh ? new ApiResult() : cursor);
        return active;
    }

    boolean finish(Request request, ApiResult result) {
        if (request != active) return false;
        active = null;
        if (result != null && result.code == 0) cursor = result;
        return true;
    }
}
