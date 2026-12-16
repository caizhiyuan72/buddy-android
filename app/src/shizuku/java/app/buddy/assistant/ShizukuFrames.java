package app.buddy.assistant;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import rikka.shizuku.Shizuku;

/** Only the GitHub Gradle variant bundles the optional Shizuku SDK. */
public final class ShizukuFrames implements ScreenCapture.Backend {
    private Shizuku.UserServiceArgs args;
    private volatile IBinder binder;
    private volatile ServiceConnection connection;

    public boolean granted() {
        return Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
    }

    public boolean ask() {
        if (!Shizuku.pingBinder()) return false;
        Shizuku.requestPermission(873);
        return true;
    }

    public void bind(Context c) {
        args = new Shizuku.UserServiceArgs(new ComponentName(c, ScreenFrameService.class))
                .daemon(false).processNameSuffix("screen_frame").version(BuildInfo.VERSION_CODE);
        connection = new ServiceConnection() {
            public void onServiceConnected(ComponentName n, IBinder b) {
                if (connection == this) binder = b;
            }
            public void onServiceDisconnected(ComponentName n) {
                if (connection == this) binder = null;
            }
        };
        Shizuku.bindUserService(args, connection);
    }

    public void unbind() {
        ServiceConnection old = connection;
        connection = null;
        binder = null;
        if (old != null) Shizuku.unbindUserService(args, old, true);
    }

    public Bitmap frame() throws Exception {
        IBinder target = binder;
        if (target == null || !target.isBinderAlive()) return null;
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        try (ParcelFileDescriptor.AutoCloseInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(pipe[0])) {
            Parcel data = Parcel.obtain();
            try (ParcelFileDescriptor output = pipe[1]) {
                data.writeInterfaceToken(ScreenFrameService.TOKEN);
                output.writeToParcel(data, 0);
                if (!target.transact(IBinder.FIRST_CALL_TRANSACTION, data, null, IBinder.FLAG_ONEWAY)) return null;
            } finally { data.recycle(); }
            FutureTask<Bitmap> decode = new FutureTask<>(() -> BitmapFactory.decodeStream(input));
            new Thread(decode, "screen-frame-decode").start();
            try { return decode.get(2500, TimeUnit.MILLISECONDS); }
            finally { decode.cancel(true); }
        }
    }
}
