package com.RobinNotBad.BiliClient.activity.settings;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.WallpaperLibrary;
import com.RobinNotBad.BiliClient.util.WallpaperRotation;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;

public final class WallpaperLibraryActivity extends BaseActivity {
    private static final int ORIGINAL_ROW = 0;
    private static final int ROTATION_ROW = WallpaperRotation.ROTATE;
    private static final int ADD_ROW = -1;
    private static final int INFO_ROW = -2;

    private final List<Integer> rows = new ArrayList<>();
    private WallpaperAdapter adapter;
    private boolean loading;
    private int available;

    private final ActivityResultLauncher<String> picker =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri == null) return;
                loading = true;
                render();
                Context app = getApplicationContext();
                CenterThreadPool.run(() -> {
                    int result = WallpaperLibrary.add(app, uri);
                    int mask = WallpaperLibrary.availableMask(app);
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        loading = false;
                        available = mask;
                        render();
                        if (result > 0) {
                            MsgUtil.showMsg(getString(R.string.wallpaper_library_saved, result));
                        } else {
                            MsgUtil.showMsg(getString(result == WallpaperLibrary.ADD_FULL
                                    ? R.string.wallpaper_library_full : R.string.wallpaper_library_invalid));
                        }
                    });
                });
            });

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_simple_list);
        setPageName(getString(R.string.wallpaper_library_title));
        RecyclerView list = findViewById(R.id.recyclerView);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new WallpaperAdapter();
        list.setAdapter(adapter);
        allowRoundEdgeScroll(list);
        loading = true;
        render();
        Context app = getApplicationContext();
        CenterThreadPool.run(() -> {
            int mask = WallpaperLibrary.availableMask(app);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                available = mask;
                loading = false;
                render();
            });
        });
    }

    private void render() {
        if (adapter == null) return;
        rows.clear();
        rows.add(INFO_ROW);
        rows.add(ORIGINAL_ROW);
        rows.add(ROTATION_ROW);
        for (int slot = 1; slot <= WallpaperRotation.SLOTS; slot++) {
            if ((available & (1 << (slot - 1))) != 0) rows.add(slot);
        }
        rows.add(ADD_ROW);
        adapter.notifyDataSetChanged();
    }

    private void select(int row) {
        if (row == ADD_ROW) {
            if (loading) return;
            if (available == WallpaperRotation.FULL_MASK) {
                MsgUtil.showMsg(getString(R.string.wallpaper_library_full));
                return;
            }
            try {
                picker.launch("image/*");
            } catch (ActivityNotFoundException error) {
                MsgUtil.showMsg(getString(R.string.wallpaper_library_no_picker));
            }
            return;
        }
        if (row == ORIGINAL_ROW || row == ROTATION_ROW) {
            if (row == ROTATION_ROW && (available & WallpaperLibrary.rotationMask()) == 0) {
                MsgUtil.showMsg(getString(R.string.wallpaper_library_no_rotation));
                return;
            }
            applyNextLaunch(row);
            return;
        }
        Context app = getApplicationContext();
        CenterThreadPool.run(() -> {
            Bitmap preview = WallpaperLibrary.preview(app, row);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) {
                    if (preview != null) preview.recycle();
                    return;
                }
                showWallpaper(row, preview);
            });
        });
    }

    private void applyNextLaunch(int mode) {
        WallpaperLibrary.setMode(mode);
        render();
        MsgUtil.showMsg(getString(R.string.wallpaper_library_next_launch));
    }

    private void showWallpaper(int slot, Bitmap preview) {
        boolean included = (WallpaperLibrary.rotationMask() & (1 << (slot - 1))) != 0;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        if (preview != null) {
            ImageView image = new ImageView(this);
            int height = (int) (112 * getResources().getDisplayMetrics().density + 0.5f);
            image.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setImageBitmap(preview);
            image.setContentDescription(getString(R.string.wallpaper_library_slot, slot));
            content.addView(image);
        }
        MaterialButton use = new MaterialButton(this);
        use.setText(R.string.wallpaper_library_only_this);
        content.addView(use);
        MaterialButton rotation = new MaterialButton(this);
        rotation.setText(included ? R.string.wallpaper_library_exclude : R.string.wallpaper_library_include);
        content.addView(rotation);
        android.app.Dialog dialog = new AdaptiveDialog.Builder(this)
                .setTitle(getString(R.string.wallpaper_library_slot, slot))
                .setView(content)
                .setNegativeButton(R.string.wallpaper_library_close, null)
                .show();
        use.setOnClickListener(v -> {
            dialog.dismiss();
            applyNextLaunch(slot);
        });
        rotation.setOnClickListener(v -> {
            WallpaperLibrary.setIncluded(slot, !included);
            dialog.dismiss();
            render();
            MsgUtil.showMsg(getString(R.string.wallpaper_library_next_launch));
        });
    }

    private final class WallpaperAdapter extends RecyclerView.Adapter<WallpaperHolder> {
        @Override public int getItemCount() {
            return rows.size();
        }
        @Override public int getItemViewType(int position) {
            return rows.get(position) == INFO_ROW ? 0 : 1;
        }

        @NonNull @Override
        public WallpaperHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            TextView item = type == 0 ? new TextView(parent.getContext()) : new MaterialButton(parent.getContext());
            item.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            if (type == 0) {
                int pad = (int) (8 * getResources().getDisplayMetrics().density + 0.5f);
                item.setPadding(pad, pad, pad, pad);
                item.setTextSize(12);
            }
            return new WallpaperHolder(item);
        }

        @Override public void onBindViewHolder(@NonNull WallpaperHolder holder, int pos) {
            int row = rows.get(pos);
            TextView item = holder.item;
            if (row == INFO_ROW) {
                item.setText(R.string.wallpaper_library_limits);
                return;
            }
            String label;
            if (row == ADD_ROW) label = getString(R.string.wallpaper_library_add);
            else if (row == ORIGINAL_ROW) label = getString(R.string.wallpaper_library_original);
            else if (row == ROTATION_ROW) label = getString(R.string.wallpaper_library_rotate);
            else label = getString(R.string.wallpaper_library_slot, row)
                    + getString((WallpaperLibrary.rotationMask() & (1 << (row - 1))) == 0
                    ? R.string.wallpaper_library_exclude_suffix : R.string.wallpaper_library_include_suffix);
            if (row >= 0 && row == WallpaperLibrary.getMode())
                label = getString(R.string.wallpaper_library_selected, label);
            item.setText(label);
            item.setEnabled(!loading);
            item.setOnClickListener(v -> select(row));
        }
    }

    private static final class WallpaperHolder extends RecyclerView.ViewHolder {
        final TextView item;
        WallpaperHolder(TextView item) {
            super(item);
            this.item = item;
        }
    }
}
