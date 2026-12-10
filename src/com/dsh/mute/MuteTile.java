package com.dsh.mute;

import android.content.Context;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** 下拉快捷面板里的静音拨片：先乐观更新磁贴，真正的切换放后台。 */
public class MuteTile extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        refresh();
    }

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        refresh();
    }

    @Override
    public void onClick() {
        super.onClick();
        final Context app = getApplicationContext();
        final boolean on = !MuteCore.isMuted(this);

        paint(on);
        new Thread(new Runnable() {
            @Override
            public void run() {
                MuteCore.setMuted(app, on);
                MuteCore.updateAlias(app, on);
            }
        }, "tile-toggle").start();
    }

    private void refresh() {
        paint(MuteCore.isMuted(this));
    }

    private void paint(boolean muted) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(muted ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(getString(muted ? R.string.tile_muted : R.string.tile_mute));
        tile.updateTile();
    }
}
