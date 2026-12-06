package com.midex.app.tiles;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import com.midex.app.BridgeClient;
import com.midex.app.TouchpadActivity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Quick Settings tile launching the Midex on-phone touchpad directly from the shade.
 */
public class MidexTouchpadTile extends TileService {
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Midex-Tile-Touchpad");
        t.setDaemon(true);
        return t;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    @Override
    public void onStartListening() {
        super.onStartListening();
        EXEC.execute(() -> {
            if (!BridgeClient.getStatus().connected) {
                BridgeClient.requestBinder(getApplicationContext());
            }
            BridgeClient.Status st = BridgeClient.getStatus();
            MAIN.post(() -> applyTileState(st));
        });
    }

    @Override
    public void onClick() {
        super.onClick();
        if (isLocked()) {
            unlockAndRun(this::openTouchpad);
            return;
        }
        openTouchpad();
    }

    private void applyTileState(BridgeClient.Status st) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setLabel("Midex 触摸板");
        if (st == null || !st.connected) {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setSubtitle("服务未激活");
        } else if (st.extId <= 0) {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setSubtitle("未接外屏");
        } else {
            tile.setState(Tile.STATE_ACTIVE);
            tile.setSubtitle("点击打开");
        }
        tile.updateTile();
    }

    @SuppressWarnings("deprecation")
    private void openTouchpad() {
        Intent intent = new Intent(this, TouchpadActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(
                    this, 4102, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else {
            startActivityAndCollapse(intent);
        }
    }
}
