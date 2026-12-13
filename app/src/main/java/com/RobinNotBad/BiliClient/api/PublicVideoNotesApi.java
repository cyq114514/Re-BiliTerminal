package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.Note;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public final class PublicVideoNotesApi {
    private static final int MAX_RESPONSE = 384 * 1024;

    private static class Client {
        static final OkHttpClient INSTANCE = new OkHttpClient.Builder()
                .cookieJar(CookieJar.NO_COOKIES)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .build();
    }

    private PublicVideoNotesApi() {}

    private static Call get(String url) {
        return Client.INSTANCE.newCall(new Request.Builder().url(url).get()
                .header("Accept", "application/json").build());
    }

    public static Call list(long aid, int page) {
        return get(PublicVideoNotes.listUrl(aid, page));
    }

    public static PublicVideoNotes.Page readPage(Response response, int page) throws IOException {
        return PublicVideoNotes.parseList(readBody(response), page);
    }

    public static Note detail(long aid, long cvid) throws IOException, JSONException {
        try (Response response = get(PublicVideoNotes.detailUrl(cvid)).execute()) {
            return NoteApi.parseNoteDetail(new JSONObject(PublicVideoNotes.detailData(readBody(response), aid, cvid)));
        }
    }

    private static String readBody(Response response) throws IOException {
        ResponseBody body = response.body();
        if (!response.isSuccessful() || body == null || body.contentLength() > MAX_RESPONSE) {
            throw new IOException("Public note unavailable");
        }
        try (InputStream input = body.byteStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            int total = 0;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > MAX_RESPONSE) throw new IOException("Public note too large");
                out.write(buffer, 0, count);
            }
            return out.toString("UTF-8");
        }
    }
}
