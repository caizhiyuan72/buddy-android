package app.buddy.assistant;

import android.os.Binder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;

/** Shizuku UserService. A single fixed screenshot operation, no caller-provided command or file path. */
public final class ScreenFrameService extends Binder {
    static final String TOKEN = "app.buddy.assistant.ScreenFrameService";

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == 16777115) { System.exit(0); return true; } // Shizuku destroy
        if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
        data.enforceInterface(TOKEN);
        ParcelFileDescriptor out = ParcelFileDescriptor.CREATOR.createFromParcel(data);
        try (OutputStream sink = new ParcelFileDescriptor.AutoCloseOutputStream(out)) {
            Process p = new ProcessBuilder("/system/bin/screencap", "-p").start();
            Thread watchdog = new Thread(() -> {
                try { if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroyForcibly(); }
                catch (InterruptedException ignored) { p.destroy(); }
            }, "screen-frame-timeout");
            watchdog.start();
            try (InputStream src = p.getInputStream()) {
                byte[] chunk = new byte[32768];
                int count;
                while ((count = src.read(chunk)) != -1) sink.write(chunk, 0, count);
            } finally { p.destroy(); }
        } catch (Exception ignored) { /* the reader uses accessibility on failure */ }
        return true;
    }
}
