package com.asim.videoplayer;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.RouteInfo;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;
import java.io.IOException;
import java.net.Inet4Address;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.SocketFactory;

/** Gets videos from Novex Player on another phone, see {@link SendActivity}. */
@RequiresApi(29)
public class ReceiveActivity extends AppCompatActivity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private Transfer.Receiver receiver;
    private ConnectivityManager.NetworkCallback joined;
    private String shown = "";
    private TextView text;
    private ProgressBar bar;
    private Button button;
    private ActivityResultLauncher<ScanOptions> scanner;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_transfer);
        SendActivity.frame(this, "Receive from Novex");
        text = findViewById(R.id.text);
        bar = findViewById(R.id.bar);
        button = findViewById(R.id.button);
        scanner = registerForActivityResult(new ScanContract(), r -> { if (r.getContents() != null) scanned(r.getContents()); });
        ready("On the other phone: open Novex Player, tap \"Send\" and choose the videos. Then scan its QR code.", "Scan QR code");
    }

    private void ready(String s, String again) {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        bar.setVisibility(View.GONE);
        text.setText(s);
        button.setText(again);
        button.setVisibility(View.VISIBLE);
        button.setOnClickListener(v -> scanner.launch(new ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan the code on the other phone")
                .setBeepEnabled(false).setOrientationLocked(false)));
    }

    void scanned(String code) {
        Transfer.Offer offer = Transfer.Offer.read(code);
        if (offer == null) {
            ready("This is not a code from Novex Player", "Scan again");
            return;
        }
        letGo();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        button.setVisibility(View.GONE);
        text.setText("Connecting...");
        Transfer.Receiver r = receiver = new Transfer.Receiver(this, offer, this::progress);
        io.execute(() -> {
            if (near(r, offer.hosts)) receive(r); // in the same Wi-Fi already
            else if (offer.wifi == null) handler.post(() -> failed(r, "The other phone was not found. Connect both phones to the same Wi-Fi, or one to the hotspot of the other"));
            else handler.post(() -> join(r, offer));
        });
    }

    /** A Wi-Fi or hotspot without internet is not the way Android takes by itself when there is mobile data. So that one is tried too. */
    @SuppressWarnings("deprecation")
    private boolean near(Transfer.Receiver r, List<String> hosts) {
        if (r.find(SocketFactory.getDefault(), hosts)) return true;
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && r.find(n.getSocketFactory(), hosts)) return true;
        }
        return false;
    }

    /** Android asks the user whether we may join. */
    private void join(Transfer.Receiver r, Transfer.Offer offer) {
        if (isDestroyed() || r != receiver) return;
        text.setText("Connecting...\n\nAllow the connection when Android asks.");
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        joined = new ConnectivityManager.NetworkCallback() {
            private boolean used;

            @Override public void onLinkPropertiesChanged(@NonNull Network n, @NonNull LinkProperties p) { // now it has an address too
                boolean address = false;
                for (LinkAddress a : p.getLinkAddresses()) address |= a.getAddress() instanceof Inet4Address;
                if (!address) return; // it comes in a moment
                List<String> hosts = hosts(p, offer);
                handler.post(() -> {
                    if (used || r != receiver || isDestroyed()) return;
                    used = true;
                    io.execute(() -> {
                        for (int i = 0; i < 4; i++) {
                            if (!r.find(n.getSocketFactory(), hosts)) continue;
                            receive(r);
                            return;
                        }
                        handler.post(() -> failed(r, "The other phone did not answer"));
                    });
                });
            }

            @Override public void onUnavailable() { handler.post(() -> failed(r, "Not connected. Keep the phones close, with Wi-Fi on, and scan again")); }
        };
        try {
            WifiNetworkSpecifier.Builder b = new WifiNetworkSpecifier.Builder().setSsid(offer.wifi);
            if (offer.wpa3) b.setWpa3Passphrase(offer.wifiPassword);
            else b.setWpa2Passphrase(offer.wifiPassword);
            cm.requestNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(b.build()).build(), joined, 60_000);
        } catch (RuntimeException e) {
            joined = null; // it was not registered
            failed(r, "This phone cannot connect. Connect both phones to the same Wi-Fi and scan again");
        }
    }

    /** The one who made the Wi-Fi hands out the addresses in it: nearly always the sender is where they come from. */
    private static List<String> hosts(LinkProperties p, Transfer.Offer offer) {
        List<String> out = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 30 && p.getDhcpServerAddress() != null) out.add(p.getDhcpServerAddress().getHostAddress());
        for (RouteInfo r : p.getRoutes()) {
            String g = r.getGateway() == null ? "0.0.0.0" : r.getGateway().getHostAddress();
            if (g != null && g.indexOf(':') < 0 && !g.equals("0.0.0.0") && !out.contains(g)) out.add(g);
        }
        for (String h : offer.hosts) if (!out.contains(h)) out.add(h);
        for (LinkAddress a : p.getLinkAddresses()) out.remove(a.getAddress().getHostAddress()); // that is us
        return out;
    }

    private void receive(Transfer.Receiver r) {
        int n = 0;
        String why = "The videos could not be received";
        try {
            n = r.receive();
        } catch (Sealed.Refused e) {
            why = e.getMessage();
        } catch (IOException e) {
            // said below
        }
        int got = n;
        String wrong = why;
        handler.post(() -> {
            if (got > 0 && Novex.changed != null) Novex.changed.run();
            if (got == 0) {
                failed(r, wrong);
                return;
            }
            if (isDestroyed() || r != receiver) return;
            letGo();
            ready((got < r.count ? "Only " + got + " of " + r.count + " videos received. Send the others again" : got == 1 ? "1 video received" : got + " videos received")
                    + "\n\nLook in the library: Novex-only videos under \"Novex videos\", others in the folder \"Novex Player\".", "Receive more");
        });
    }

    private void failed(Transfer.Receiver r, String why) {
        if (isDestroyed() || r != receiver) return;
        letGo();
        ready(why, "Scan again");
    }

    private void progress(int index, int count, String name, long done, long size) {
        String now = SendActivity.line("Receiving", index, count, name, done, size);
        if (now.equals(shown)) return;
        shown = now;
        handler.post(() -> {
            if (isDestroyed() || receiver == null) return;
            bar.setVisibility(View.VISIBLE);
            bar.setProgress((int) (done * 100 / size));
            text.setText(now);
        });
    }

    /** Ends the connection, and the phone goes back to its own Wi-Fi. */
    private void letGo() {
        if (receiver != null) receiver.close();
        receiver = null;
        try {
            if (joined != null) ((ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE)).unregisterNetworkCallback(joined);
        } catch (IllegalArgumentException e) {
            // Android has given up on it already
        }
        joined = null;
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        letGo();
        io.shutdown();
    }
}
