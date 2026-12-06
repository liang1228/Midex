package com.midex.app.tiles;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import com.midex.app.BridgeClient;
import com.midex.app.BridgeService;
import com.midex.app.MainActivity;
import com.midex.app.diagnostics.MidexLogStore;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Quick Settings tile toggling Midex external desktop <-> mirroring without unplugging.
 */
public class MidexDesktopTile extends TileService {
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Midex-Tile-Desktop");
        t.setDaemon(true);
        return t;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private volatile BridgeClient.Status lastStatus = new BridgeClient.Status();

    @Override
    public void onStartListening() {
        super.onStartListening();
        refreshAsync();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (isLocked()) {
            unlockAndRun(this::handleClick);
            return;
        }
        handleClick();
    }

    private void handleClick() {
        BridgeClient.Status st = lastStatus;
        if (st == null || !st.connected) {
            openConsole();
            return;
        }
        if (st.extId <= 0) {
            refreshAsync();
            return;
        }
        EXEC.execute(() -> {
            int nextMode = BridgeClient.toggleMirrorMode();
            BridgeService.refreshFromReceiver(getApplicationContext());
            MidexLogStore.i("Tile", "控制中心切换外屏模式 mirrorMode=" + nextMode);
            BridgeClient.Status updated = BridgeClient.getStatus();
            lastStatus = updated;
            MAIN.post(() -> applyTileState(updated));
        });
    }

    private void refreshAsync() {
        EXEC.execute(() -> {
            if (!BridgeClient.getStatus().connected) {
                BridgeClient.requestBinder(getApplicationContext());
            }
            BridgeClient.Status st = BridgeClient.getStatus();
            lastStatus = st;
            MAIN.post(() -> applyTileState(st));
        });
    }

    private void applyTileState(BridgeClient.Status st) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setLabel("Midex 桌面");
        if (st == null || !st.connected) {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setSubtitle("服务未激活");
        } else if (st.extId <= 0) {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setSubtitle("未接外屏");
        } else if (st.mirrorMode == 0) {
            tile.setState(Tile.STATE_ACTIVE);
            tile.setSubtitle("扩展桌面");
        } else {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setSubtitle("镜像模式");
        }
        tile.updateTile();
    }

    @SuppressWarnings("deprecation")
    private void openConsole() {
        Intent intent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(
                    this, 4101, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else {
            startActivityAndCollapse(intent);
        }
    }
}
