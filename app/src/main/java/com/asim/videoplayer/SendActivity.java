package com.asim.videoplayer;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.wifi.SoftApConfiguration;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.journeyapps.barcodescanner.BarcodeEncoder;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Sends videos to Novex Player on another phone: makes a Wi-Fi of its own and shows how to get in as a QR code. */
@RequiresApi(29)
public class SendActivity extends AppCompatActivity {
    /** What to send. Too big for an Intent. */
    static List<Video> videos = Collections.emptyList();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Transfer.Offer offer = Transfer.Offer.make();
    private List<Video> which;
    private Transfer.Sender sender;
    private final Runnable noAnswer = this::sameWifi; // some phones never say yes or no
    private WifiManager.LocalOnlyHotspotReservation wifi;
    private int stored, tries;
    private String shown = "";
    private TextView text;
    private ProgressBar bar;
    private ImageView code;
    private Button button;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        which = videos;
        if (which.isEmpty()) { // Android had closed the app meanwhile
            finish();
            return;
        }
        setContentView(R.layout.activity_transfer);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        frame(this, "Send to Novex");
        text = findViewById(R.id.text);
        bar = findViewById(R.id.bar);
        code = findViewById(R.id.code);
        button = findViewById(R.id.button);
        ActivityResultLauncher<String> permission = registerForActivityResult(new ActivityResultContracts.RequestPermission(), r -> begin());
        try {
            sender = new Transfer.Sender(this, offer, which, this::progress, () -> handler.post(this::oneMore));
        } catch (IOException e) {
            text.setText("Sending does not work on this phone");
            return;
        }
        text.setText("Preparing...");
        if (Build.VERSION.SDK_INT < 33) sameWifi(); // for a Wi-Fi of our own Android wants the permission for the location there
        else if (allowed()) begin();
        else permission.launch(Manifest.permission.NEARBY_WIFI_DEVICES);
    }

    /** The same for the receiving screen. */
    static void frame(AppCompatActivity a, String title) {
        ViewCompat.setOnApplyWindowInsetsListener(a.findViewById(R.id.root), (v, in) -> {
            Insets i = in.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        ((TextView) a.findViewById(R.id.title)).setText(title);
        a.findViewById(R.id.upBtn).setOnClickListener(v -> a.getOnBackPressedDispatcher().onBackPressed());
        a.getOnBackPressedDispatcher().addCallback(a, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (a.findViewById(R.id.bar).getVisibility() != View.VISIBLE) a.finish();
                else new AlertDialog.Builder(a).setTitle("Stop the transfer?").setMessage("Videos that are not finished must be sent again.")
                        .setPositiveButton("Stop", (d, w) -> a.finish()).setNegativeButton("Continue", null).show();
            }
        });
    }

    @RequiresApi(33)
    private boolean allowed() { return checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED; }

    /** Without the permission, or where Android does not allow a Wi-Fi of our own, it still works when both phones are in the same Wi-Fi. */
    private void begin() {
        if (isFinishing()) return;
        handler.postDelayed(noAnswer, 10_000);
        try {
            getSystemService(WifiManager.class).startLocalOnlyHotspot(new WifiManager.LocalOnlyHotspotCallback() {
                @Override public void onStarted(WifiManager.LocalOnlyHotspotReservation r) {
                    if (isDestroyed()) {
                        r.close();
                        return;
                    }
                    handler.removeCallbacks(noAnswer);
                    wifi = r;
                    readWifi(r);
                    waitForAddress();
                }

                @Override public void onFailed(int reason) { sameWifi(); }
                @Override public void onStopped() { if (!isDestroyed()) end("The connection was closed. Go back and try again"); }
            }, handler);
        } catch (RuntimeException e) { // not allowed, or another app has one
            sameWifi();
        }
    }

    @SuppressWarnings("deprecation")
    private void readWifi(WifiManager.LocalOnlyHotspotReservation r) {
        if (Build.VERSION.SDK_INT >= 30) {
            SoftApConfiguration c = r.getSoftApConfiguration();
            offer.wifi = c.getSsid();
            offer.wifiPassword = c.getPassphrase();
            offer.wpa3 = c.getSecurityType() == SoftApConfiguration.SECURITY_TYPE_WPA3_SAE;
        } else {
            WifiConfiguration c = r.getWifiConfiguration();
            offer.wifi = c.SSID;
            offer.wifiPassword = c.preSharedKey;
        }
    }

    /** Our own Wi-Fi gets its address a moment later. */
    private void waitForAddress() {
        if (isDestroyed()) return;
        offer.hosts = addresses();
        if (tries++ < 4 || offer.hosts.isEmpty() && tries < 20) handler.postDelayed(this::waitForAddress, 250);
        else showCode();
    }

    private void sameWifi() {
        handler.removeCallbacks(noAnswer);
        if (isDestroyed() || wifi != null) return;
        offer.hosts = addresses();
        if (offer.hosts.isEmpty()) {
            text.setText(Build.VERSION.SDK_INT < 33 ? "Connect both phones to the same Wi-Fi.\n\nNo Wi-Fi? Turn on the hotspot of this phone and connect the other phone to it. Mobile data is not needed.\n\nThen try again"
                    : !allowed() ? "Allow the permission, or connect both phones to the same Wi-Fi. Then try again"
                    : "Turn on Wi-Fi, turn off your hotspot, and try again");
            button.setText("Try again");
            button.setVisibility(View.VISIBLE);
            button.setOnClickListener(v -> recreate());
            return;
        }
        showCode();
    }

    /** Of this phone in a Wi-Fi. Not the ones of the mobile network or a VPN. */
    static List<String> addresses() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback() || n.getName().matches("(rmnet|ccmni|r_rmnet|tun|ppp|dummy|v4-|clat).*")) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) if (a instanceof Inet4Address && a.isSiteLocalAddress()) out.add(a.getHostAddress());
            }
        } catch (SocketException | RuntimeException e) {
            // then the receiver asks its Wi-Fi where we are
        }
        return out;
    }

    private void showCode() {
        try {
            Bitmap b = new BarcodeEncoder().encodeBitmap(offer.text(), BarcodeFormat.QR_CODE, 800, 800);
            code.setImageBitmap(b);
            code.setVisibility(View.VISIBLE);
        } catch (WriterException | RuntimeException e) {
            text.setText("Sending does not work on this phone");
            return;
        }
        long bytes = 0;
        for (Video v : which) bytes += v.size;
        text.setText((which.size() == 1 ? which.get(0).name : which.size() + " videos") + "  •  " + Util.size(bytes)
                + "\n\nOn the other phone: open Novex Player and tap \"Receive\". Then scan this code."
                + (offer.wifi == null ? "\n\nBoth phones must be in the same Wi-Fi, or one in the hotspot of the other." : ""));
    }

    private void progress(int index, int count, String name, long done, long size) {
        String now = line("Sending", index, count, name, done, size);
        if (now.equals(shown)) return;
        shown = now;
        handler.post(() -> {
            if (isDestroyed()) return;
            code.setVisibility(View.GONE);
            bar.setVisibility(View.VISIBLE);
            bar.setProgress((int) (done * 100 / size));
            text.setText(now);
        });
    }

    static String line(String what, int index, int count, String name, long done, long size) {
        return what + (count > 1 ? " " + (index + 1) + " of " + count : "") + "\n" + name + "\n" + done * 100 / Math.max(1, size) + "%\n\nKeep both phones close, with Novex Player open.";
    }

    private void oneMore() {
        if (isDestroyed() || ++stored < which.size()) return;
        end(stored == 1 ? "Sent" : stored + " videos sent");
        setResult(RESULT_OK);
    }

    private void end(String s) {
        handler.removeCallbacksAndMessages(null);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        code.setVisibility(View.GONE);
        bar.setVisibility(View.GONE);
        text.setText(s);
        button.setText("Done");
        button.setVisibility(View.VISIBLE);
        button.setOnClickListener(v -> finish());
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (sender != null) sender.close();
        if (wifi != null) wifi.close();
    }
}
