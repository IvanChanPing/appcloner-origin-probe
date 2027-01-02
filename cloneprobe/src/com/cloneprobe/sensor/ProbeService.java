package com.cloneprobe.sensor;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

/** Minimal service used to see App Cloner service/manifest/process rewrites. */
public class ProbeService extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.i("CLONEPROBE", "ProbeService.onStartCommand");
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
