package com.dsh.mute;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** 下拉快捷面板里的静音拨片，状态与桌面图标一致。 */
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
        boolean on = !MuteCore.isMuted(this);
        MuteCore.setMuted(this, on);
        MuteCore.updateAlias(this, on);
        refresh();
    }

    private void refresh() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean on = MuteCore.isMuted(this);
        tile.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(getString(on ? R.string.tile_muted : R.string.tile_mute));
        tile.updateTile();
    }
}
