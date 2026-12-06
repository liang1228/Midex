package com.midex.app.tiles;

import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import com.midex.app.BridgeClient;
import com.midex.app.BridgeService;
import com.midex.app.diagnostics.MidexLogStore;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Quick Settings tile toggling internal OLED screen-off casting while keeping the external display awake.
 */
public class MidexScreenOffTile extends TileService {
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Midex-Tile-ScreenOff");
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
        if (st == null || !st.connected || st.extId <= 0) {
            refreshAsync();
            return;
        }
        EXEC.execute(() -> {
            int next = BridgeClient.toggleInternalScreenOff();
            BridgeService.refreshFromReceiver(getApplicationContext());
            MidexLogStore.i("Tile", "控制中心切换熄屏投屏 state=" + next);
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
        tile.setLabel("熄屏投屏");
        if (st == null || !st.connected || st.extId <= 0) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            tile.setSubtitle("需先连接外屏");
        } else if (st.internalScreenOff) {
            tile.setState(Tile.STATE_ACTIVE);
            tile.setSubtitle("内屏已熄灭");
        } else {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setSubtitle("熄灭手机屏");
        }
        tile.updateTile();
    }
}
