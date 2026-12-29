package com.opentripper;

import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * Quick Settings Tile (supports Samsung S25+ One UI Quick Panel).
 * Tap to toggle Tripper Pod connection without opening the full app.
 */
public class TripperTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTileState();
    }

    @Override
    public void onClick() {
        super.onClick();
        TripperService svc = TripperService.getInstance();
        if (svc != null && svc.getBridge() != null && svc.getBridge().isConnected()) {
            svc.getBridge().disconnect();
        } else {
            Intent intent = new Intent(this, TripperService.class);
            intent.setAction(TripperActionReceiver.ACTION_CONNECT);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent);
                } else {
                    startService(intent);
                }
            } catch (Throwable ignored) {}
        }
        updateTileState();
    }

    private void updateTileState() {
        Tile tile = getQsTile();
        if (tile == null) return;
        TripperService svc = TripperService.getInstance();
        boolean connected = svc != null && svc.getBridge() != null && svc.getBridge().isConnected();
        boolean scanning = svc != null && svc.getBridge() != null
                && (svc.getBridge().getState() == TripperBridge.State.SCANNING
                || svc.getBridge().getState() == TripperBridge.State.CONNECTING);

        if (connected) {
            tile.setState(Tile.STATE_ACTIVE);
            tile.setLabel("Tripper ON");
        } else if (scanning) {
            tile.setState(Tile.STATE_ACTIVE);
            tile.setLabel("Searching...");
        } else {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setLabel("OpenTripper");
        }
        tile.updateTile();
    }
}
