package com.kacperports.chargectl;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts the charging daemon after boot (the daemon itself refuses to run twice). */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                RootShell sh = RootShell.get();
                String base = sh.run("[ -d " + MainActivity.MOD_PATH + " ] && echo " + MainActivity.MOD_PATH
                        + " || echo " + MainActivity.APP_BASE, 15000).out.trim();
                sh.run(MainActivity.daemonCmd(base), 15000);
            } finally {
                pending.finish();
            }
        }).start();
    }
}
