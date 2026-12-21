package com.RobinNotBad.BiliClient.activity.image;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Browses only the requested local MediaStore collection; never scans directories or copies media. */
public final class BuiltinImagePickerActivity extends BaseActivity {
    private static final String MAX_IMAGES = "max_images";
    private static final String SELECTED = "selected_images";
    private static final String ASKED = "asked_for_images";
    private static final int REQUEST_READ = 401;
    private static final int PAGE = 60;
    private static final int MAX_IMAGES_LIMIT = 9;
    private static final Uri IMAGES = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
    private static final String ID = MediaStore.Images.Media._ID;
    private static final String NAME = MediaStore.Images.Media.DISPLAY_NAME;
    private static final String MIME = MediaStore.Images.Media.MIME_TYPE;

    private final ArrayList<Photo> photos = new ArrayList<>();
    private final LinkedHashSet<Long> selected = new LinkedHashSet<>();
    private boolean video;
    private int maxImages;
    private long before = Long.MAX_VALUE;
    private boolean more = true;
    private boolean asked;
    private boolean hadReadAccess;
    private CancellationSignal load;
    private RecyclerView grid;
    private PhotoAdapter adapter;
    private TextView stateText;
    private Button retry;
    private Button done;
    private ProgressBar progress;

    public static Intent intent(Context context, int maxImages) {
        return new Intent(context, BuiltinImagePickerActivity.class).putExtra(MAX_IMAGES, maxImages);
    }

    /** Single video only; an explicit in-app fallback for ROMs without a usable external picker. */
    public static Intent videoIntent(Context context) {
        return new Intent(context, BuiltinImagePickerActivity.class).setType("video/*");
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_builtin_image_picker);
        video = "video/*".equals(getIntent().getType());
        setPageName(getString(video ? R.string.builtin_video_title : R.string.builtin_picker_title));
        findViewById(R.id.pageName).setOnClickListener(v -> finish());
        setResult(RESULT_CANCELED);

        maxImages = video ? 1 : Math.max(1, Math.min(MAX_IMAGES_LIMIT, getIntent().getIntExtra(MAX_IMAGES, 1)));
        if (state != null) {
            asked = state.getBoolean(ASKED);
            long[] saved = state.getLongArray(SELECTED);
            if (maxImages > 1 && saved != null) for (long id : saved) {
                if (id > 0 && selected.size() < maxImages) selected.add(id);
            }
        }

        grid = findViewById(R.id.recyclerView);
        stateText = findViewById(R.id.builtin_picker_state);
        retry = findViewById(R.id.builtin_picker_retry);
        done = findViewById(R.id.builtin_picker_done);
        progress = findViewById(R.id.builtin_picker_progress);
        int width = getResources().getConfiguration().screenWidthDp;
        int spanCount = width < 320 ? 2 : width < 520 ? 3 : 4;
        GridLayoutManager layout = new GridLayoutManager(this, video ? 1 : spanCount);
        grid.setLayoutManager(layout);
        adapter = new PhotoAdapter();
        grid.setAdapter(adapter);
        allowRoundEdgeScroll(grid);
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
                if (dy > 0 && layout.findLastVisibleItemPosition() >= photos.size() - 12) loadNext();
            }
        });
        retry.setOnClickListener(v -> {
            if (!canRead()) retryReadPermission();
            else if (photos.isEmpty()) resetAndLoad();
            else loadNext();
        });
        done.setOnClickListener(v -> finishSelection(new ArrayList<>(selected)));
        updateDone();
    }

    @Override protected void onResume() {
        super.onResume();
        if (canRead()) {
            if (!hadReadAccess && load == null) resetAndLoad();
        } else {
            if (hadReadAccess) {
                cancelLoad();
                selected.clear();
                photos.clear();
                adapter.notifyDataSetChanged();
                updateDone();
            }
            hadReadAccess = false;
            if (!asked && Build.VERSION.SDK_INT >= 23) requestRead();
            else showState(permissionMessage(), true);
        }
    }

    private int permissionMessage() {
        return video ? R.string.builtin_video_permission : R.string.builtin_picker_permission;
    }

    private boolean canRead() {
        // The app targets Android 26: READ_EXTERNAL_STORAGE is also the legacy grant on newer OSes.
        return androidx.core.content.ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void retryReadPermission() {
        if (Build.VERSION.SDK_INT >= 23 && asked
                && !shouldShowRequestPermissionRationale(Manifest.permission.READ_EXTERNAL_STORAGE)) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null)));
            } catch (ActivityNotFoundException | SecurityException ignored) {
                MsgUtil.showMsg(getString(permissionMessage()));
            }
        } else requestRead();
    }

    private void requestRead() {
        if (Build.VERSION.SDK_INT >= 23) {
            asked = true;
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQUEST_READ);
        } else showState(permissionMessage(), true);
    }

    @Override public void onRequestPermissionsResult(int code, @NonNull String[] permissions,
                                                     @NonNull int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code != REQUEST_READ || isFinishing() || isDestroyed()) return;
        if (canRead()) {
            if (!hadReadAccess) resetAndLoad();
        } else showState(permissionMessage(), true);
    }

    private void resetAndLoad() {
        cancelLoad();
        hadReadAccess = true;
        before = Long.MAX_VALUE;
        more = true;
        photos.clear();
        adapter.notifyDataSetChanged();
        loadNext();
    }

    private void loadNext() {
        if (!more || load != null || isFinishing() || isDestroyed() || !canRead()) return;
        CancellationSignal request = new CancellationSignal();
        load = request;
        long key = before;
        Context app = getApplicationContext();
        progress.setVisibility(View.VISIBLE);
        stateText.setVisibility(View.GONE);
        retry.setVisibility(View.GONE);
        CenterThreadPool.run(() -> {
            Page result = null;
            try {
                result = readPage(app, key, request, video);
            } catch (RuntimeException ignored) {
                // A missing/disabled OEM MediaStore or unmounted volume isn't a crash.
            }
            final Page page = result;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || load != request) return;
                load = null;
                progress.setVisibility(View.GONE);
                if (!canRead()) {
                    selected.clear();
                    photos.clear();
                    hadReadAccess = false;
                    adapter.notifyDataSetChanged();
                    updateDone();
                    showState(permissionMessage(), true);
                    return;
                }
                if (page == null) {
                    showState(video ? R.string.builtin_video_read_error : R.string.builtin_picker_read_error, true);
                    return;
                }
                int start = photos.size();
                photos.addAll(page.photos);
                more = page.more;
                if (!page.photos.isEmpty()) before = page.photos.get(page.photos.size() - 1).id;
                adapter.notifyItemRangeInserted(start, page.photos.size());
                if (photos.isEmpty()) showState(video ? R.string.builtin_video_empty : R.string.builtin_picker_empty, true);
            });
        });
    }

    private static Page readPage(Context context, long before, CancellationSignal cancel, boolean video) {
        ArrayList<Photo> result = new ArrayList<>();
        // Old providers don't accept Bundle query limits; stop after the first 61 rows.
        try (Cursor rows = context.getContentResolver().query(
                video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : IMAGES, new String[]{ID, NAME},
                MIME + " LIKE ? AND " + ID + " < ?", new String[]{video ? "video/%" : "image/%", String.valueOf(before)},
                ID + " DESC", cancel)) {
            if (rows == null) return null;
            while (rows.moveToNext()) {
                long id = rows.getLong(0);
                if (id <= 0) continue;
                if (result.size() == PAGE) return new Page(result, true);
                result.add(new Photo(id, rows.getString(1)));
            }
        }
        return new Page(result, false);
    }

    private void showState(int label, boolean showRetry) {
        progress.setVisibility(View.GONE);
        stateText.setText(label);
        stateText.setVisibility(photos.isEmpty() ? View.VISIBLE : View.GONE);
        retry.setText(canRead() ? R.string.builtin_picker_retry : (video ? R.string.builtin_video_grant : R.string.builtin_picker_grant));
        retry.setVisibility(showRetry ? View.VISIBLE : View.GONE);
        if (!photos.isEmpty()) MsgUtil.showMsg(getString(label));
    }

    private void tap(Photo photo, int position) {
        if (!canRead()) {
            showState(permissionMessage(), true);
            return;
        }
        if (maxImages == 1) {
            finishSelection(java.util.Collections.singletonList(photo.id));
            return;
        }
        if (!selected.remove(photo.id)) {
            if (selected.size() >= maxImages) {
                MsgUtil.showMsg(getString(R.string.builtin_picker_limit_reached));
                return;
            }
            selected.add(photo.id);
        }
        adapter.notifyItemChanged(position);
        updateDone();
    }

    private void updateDone() {
        done.setVisibility(maxImages > 1 ? View.VISIBLE : View.GONE);
        done.setEnabled(!selected.isEmpty());
        done.setText(getString(R.string.builtin_picker_done, selected.size(), maxImages));
    }

    private void finishSelection(List<Long> ids) {
        if (ids.isEmpty() || !canRead()) return;
        // The video consumer is in this app and already has read access. No URI grant is exported.
        Intent result = video ? new Intent().setData(ContentUris.withAppendedId(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ids.get(0))) : resultForIds(ids);
        setResult(RESULT_OK, result);
        finish();
    }

    static Intent resultForIds(List<Long> ids) {
        Uri first = ContentUris.withAppendedId(IMAGES, ids.get(0));
        ClipData clip = new ClipData("images", new String[]{"image/*"}, new ClipData.Item(first));
        for (int i = 1; i < ids.size(); i++) {
            clip.addItem(new ClipData.Item(ContentUris.withAppendedId(IMAGES, ids.get(i))));
        }
        Intent result = new Intent().setData(first).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        result.setClipData(clip);
        return result;
    }

    private void cancelLoad() {
        if (load != null) load.cancel();
        load = null;
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(ASKED, asked);
        long[] ids = new long[selected.size()];
        int i = 0;
        for (long id : selected) ids[i++] = id;
        out.putLongArray(SELECTED, ids);
    }

    @Override protected void onDestroy() {
        cancelLoad();
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class Page {
        final List<Photo> photos;
        final boolean more;
        Page(List<Photo> photos, boolean more) { this.photos = photos; this.more = more; }
    }

    private static final class Photo {
        final long id;
        final String label;
        Photo(long id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    private final class PhotoAdapter extends RecyclerView.Adapter<PhotoHolder> {
        // RecyclerView may recycle animated rows after this Activity is destroyed.
        // Keep the original lifecycle-bound manager rather than resolving it again at teardown.
        private final RequestManager thumbnails = video ? null : Glide.with(BuiltinImagePickerActivity.this);

        PhotoAdapter() { setHasStableIds(true); }
        @Override public long getItemId(int position) { return photos.get(position).id; }
        @Override public int getItemCount() { return photos.size(); }

        @NonNull @Override public PhotoHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            FrameLayout tile = new FrameLayout(parent.getContext());
            if (video) {
                // No frame extraction/Glide decode on low-memory watches; filenames can wrap.
                TextView label = new TextView(parent.getContext());
                label.setMinHeight(dp(48));
                label.setPadding(dp(8), dp(4), dp(8), dp(4));
                label.setGravity(Gravity.CENTER);
                label.setMaxLines(3);
                label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                label.setTextSize(14);
                tile.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
                tile.setFocusable(true);
                tile.addView(label, new FrameLayout.LayoutParams(-1, -2));
                return clickable(new PhotoHolder(tile, null, label));
            }
            RecyclerView.LayoutParams size = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(76));
            size.setMargins(dp(3), dp(3), dp(3), dp(3));
            tile.setLayoutParams(size);
            tile.setFocusable(true);
            ImageView image = new ImageView(parent.getContext());
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            tile.addView(image, new FrameLayout.LayoutParams(-1, -1));

            TextView check = new TextView(parent.getContext());
            check.setText("✓");
            check.setGravity(Gravity.CENTER);
            check.setTextColor(0xFFFFFFFF);
            check.setBackgroundColor(0xDD263251);
            check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            tile.addView(check, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP | Gravity.END));
            return clickable(new PhotoHolder(tile, image, check));
        }

        private PhotoHolder clickable(PhotoHolder holder) {
            holder.itemView.setOnClickListener(v -> {
                int position = holder.getAdapterPosition();
                if (position != RecyclerView.NO_POSITION) tap(photos.get(position), position);
            });
            return holder;
        }

        @Override public void onBindViewHolder(@NonNull PhotoHolder holder, int position) {
            Photo photo = photos.get(position);
            boolean picked = selected.contains(photo.id);
            String label = photo.label == null || photo.label.isEmpty()
                    ? getString(video ? R.string.builtin_video_item : R.string.builtin_picker_photo, position + 1) : photo.label;
            holder.itemView.setContentDescription(label);
            if (video) {
                holder.check.setText(label);
                return;
            }
            holder.itemView.setSelected(picked);
            holder.check.setVisibility(picked ? View.VISIBLE : View.GONE);
            thumbnails.load(ContentUris.withAppendedId(IMAGES, photo.id))
                    .override(dp(128)).centerCrop().placeholder(R.drawable.icon_image)
                    .error(R.drawable.icon_image).diskCacheStrategy(DiskCacheStrategy.NONE)
                    .into(holder.image);
        }

        @Override public void onViewRecycled(@NonNull PhotoHolder holder) {
            if (!video) thumbnails.clear(holder.image);
            super.onViewRecycled(holder);
        }
    }

    private static final class PhotoHolder extends RecyclerView.ViewHolder {
        final ImageView image;
        final TextView check;
        PhotoHolder(View tile, ImageView image, TextView check) {
            super(tile);
            this.image = image;
            this.check = check;
        }
    }
}
