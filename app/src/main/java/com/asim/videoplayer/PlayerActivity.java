package com.asim.videoplayer;

import android.app.Dialog;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.util.Rational;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.OrientationEventListener;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.text.TextOutput;
import androidx.media3.exoplayer.text.TextRenderer;
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.session.MediaSession;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.DefaultTrackNameProvider;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/** The full screen player. */
@OptIn(markerClass = UnstableApi.class)
public class PlayerActivity extends AppCompatActivity {
    static final String EXTRA_QUEUE = "queue", EXTRA_LIST = "list"; // the name of the user's own playlist
    private static final long RETRY_MS = 5000;
    static final String[] EARS = {"Stereo (default)", "Mono (same sound in both ears)", "Left channel only", "Right channel only", "Swap left and right"};
    static final String[] ASPECTS = {"Fit", "Crop", "Stretch", "16:9", "4:3"};
    private static int sessions;

    /** Plays the videos of the private folder: nothing of them may be seen outside of the app. See PrivatePlayerActivity. */
    boolean secret() { return false; }

    /** Always dark, whatever the theme of the app is: nothing bright around a video, also not its menus. */
    @Override protected void attachBaseContext(Context c) {
        getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        super.attachBaseContext(c);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Store store;
    private ExoPlayer exo;
    private MediaSession session;
    private AudioFx fx;
    private DelayedText delayedText;
    private DelayedSound delayedSound;
    private final SoundShaper shaper = new SoundShaper();
    private SteadyVideo video;
    private String videoDecoder = ""; // the name of the one at work
    private Picture picture;
    private Dialog dialog;
    private String newSubtitle; // file just added, chosen as soon as its track is there
    private SeekFixer fixer;
    private Gestures gestures;
    private AudioManager audio;

    private PlayerView playerView;
    private AspectRatioFrameLayout frame;
    private View controls, unlockBtn;
    private TextView title, timeText, durationText, prepText, osd, skipLeft, skipRight, speedBtn, decoderBtn;
    private View clock;
    private SeekBar seekBar;
    private ImageButton playBtn;
    private ActivityResultLauncher<String[]> subtitlePicker;

    private boolean started, resumeOnStart, userRotated, softwareDecoder, triedSoftware, triedSound, inPip, playIconIsPause = true;
    private long wanted; // where to go on, as soon as the video can seek
    private String unfixable; // key of the video that cannot be made seekable
    private long shownSec = -1, shownDuration = -1, lastSave, lastRecovery;
    private int aspect;
    private float zoom = 1f;
    // volume 0..1 is the phone's own volume, 1..2 is extra boost
    private float volume, brightness;
    // dragging the bar or swiping
    private boolean scrubbing;
    private long scrubFrom, scrubTo, scrubWaiting = C.TIME_UNSET;
    // several quick double taps add up
    private long skipSum, skipAt;
    private long loopA = C.TIME_UNSET, loopB = C.TIME_UNSET, sleepAt;
    private boolean sleepAtEnd;
    private int streamTry;
    private int netTry;
    private boolean errorShown;
    private PictureInPictureParams sentPipParams;
    private float speedBeforeHold;
    private volatile long frameUs = C.TIME_UNSET; // the picture on the screen, set by the player's own thread
    private volatile Runnable frameShown; // while single pictures are looked at
    private String saving = "";
    private String keeping; // the last video that Novex was asked to keep
    private int edge; // the height of the phone's own buttons, or of its gesture line
    private boolean guarded; // a Novex-only video is open: no way for its picture or sound out of the app
    private long sentTo = C.TIME_UNSET, wantedAt; // see place()
    private long credits, tickedAt = -1; // how long before the end the next video starts, and where the last tick was

    private final Runnable hideControls = () -> { if (wantsToPlay() && !scrubbing) setControls(false); };
    private final Runnable hideOsd = () -> osd.setVisibility(View.GONE);
    private final Runnable hidePrep = () -> prepText.setVisibility(View.GONE);
    /** Above the video while the buttons are there, and never over something more important. */
    private final Consumer<String> saveProgress = s -> {
        if (inPip || controls.getVisibility() != View.VISIBLE) return;
        if (prepText.getVisibility() == View.VISIBLE && !saving.contentEquals(prepText.getText())) return;
        saving = s;
        prep(s, false);
        later(hidePrep, 1200); // the next one comes before that
    };
    private final Runnable hideUnlock = () -> unlockBtn.setVisibility(View.GONE);
    private final Runnable hideSkips = () -> {
        skipLeft.setVisibility(View.GONE);
        skipRight.setVisibility(View.GONE);
    };
    /** After a delay changed: subtitles already thrown away must be read again, and the sound lined up anew. A seek does both. */
    private final Runnable reread = () -> {
        if (exo != null && exo.isCurrentMediaItemSeekable() && exo.getPlaybackState() == Player.STATE_READY) exo.seekTo(place(position() - 1));
    };
    /** Every call waits for the system, so: never while opening, several changes at once, and only real changes. */
    private final Runnable sendPipParams = () -> {
        if (Build.VERSION.SDK_INT < 31 || exo == null || !pipSupported()) return;
        PictureInPictureParams p = pipParams();
        if (p.equals(sentPipParams)) return;
        sentPipParams = p;
        setPictureInPictureParams(p);
    };
    /** The settings page, or one of our own menus. */
    private final SharedPreferences.OnSharedPreferenceChangeListener settings = (p, key) -> { if (exo != null) changed(key); };
    /** A new surface is empty until the next picture, and a paused video has no next one. */
    private final Runnable repaint = new Runnable() {
        @Override public void run() {
            if (exo == null || !started || exo.getPlayWhenReady() || exo.getPlaybackState() != Player.STATE_READY || !exo.isCurrentMediaItemSeekable()) return;
            if (picture.ready()) exo.seekTo(place(position()));
            else later(this, 100);
        }
    };
    private final Runnable sleepNow = () -> {
        sleepAt = 0;
        resumeOnStart = false; // it ran out while we were away: stay quiet when coming back
        if (exo != null) exo.pause();
    };

    /** The internet was gone: try again by itself, but only for someone who is still waiting for the video. */
    private final Runnable retryNet = () -> {
        if (exo == null || !errorShown || exo.getPlaybackState() != Player.STATE_IDLE) return;
        if (!exo.getPlayWhenReady()) { // paused while waiting
            prep("No connection. Press play to try again", false);
            return;
        }
        netTry++;
        exo.prepare();
    };

    /**
     * Where to send the player to be at this place. With a later sound the clock jumps ahead by the delay as soon as
     * the sound starts. Without this every skip and every opening would lose that much. A paused video stays where it is sent.
     */
    long place(long ms, boolean playing) {
        wantedAt = Math.max(0, ms);
        boolean sound = !exo.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO);
        return sentTo = playing && sound ? Math.max(0, wantedAt - Math.max(0, delayedSound.delayUs / 1000)) : wantedAt;
    }

    private long place(long ms) { return place(ms, exo.getPlayWhenReady()); }

    /** Until the sound starts the clock still stands at the earlier place: closed or skipped again now, it would lose the delay each time. */
    long position() {
        long at = exo.getCurrentPosition();
        return at == sentTo ? wantedAt : at;
    }

    /** Runs only while playing: the clock, A-B repeat and saving the position. */
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (exo == null || !exo.isPlaying()) return;
            long pos = position();
            if (loopB != C.TIME_UNSET && pos >= loopB && !scrubbing) exo.seekTo(place(loopA));
            long end = duration() - credits;
            boolean over = credits > 0 && credits * 2 <= duration() && !scrubbing && tickedAt >= 0 && tickedAt < end && pos >= end;
            tickedAt = scrubbing ? -1 : pos;
            if (over && skipCredits()) pos = position(); // of the next video
            if (controls.getVisibility() == View.VISIBLE && !scrubbing) showTime(pos);
            long now = SystemClock.elapsedRealtime();
            if (now - lastSave > 15_000) savePosition();
            handler.postDelayed(this, loopB != C.TIME_UNSET ? 80 : started ? 250 : 2000);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        unpack(getIntent());
        // Android made this screen anew (new font size, language ...): go on with the video that was playing, not the first one.
        if (state != null && state.containsKey("video")) {
            getIntent().setDataAndType(Uri.parse(state.getString("video")), getIntent().getType());
            if (state.getBoolean("many")) getIntent().putExtra(EXTRA_QUEUE, true).putExtra(EXTRA_LIST, state.getString("list")); // this may be an older intent
        }
        if (getIntent().getData() == null) {
            toast("Video not found");
            finish();
            return;
        }
        if (!allowed(getIntent().getData())) {
            finish();
            return;
        }
        if (secret()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE); // no screenshots, no picture among the recent apps
        setContentView(R.layout.activity_player);
        guest = state == null && foreign(getIntent());
        turning = new OrientationEventListener(this) {
            @Override public void onOrientationChanged(int degrees) { if (degrees != ORIENTATION_UNKNOWN) held(degrees); } // lying on a table
        };
        if (secret()) ((SurfaceView) ((PlayerView) findViewById(R.id.playerView)).getVideoSurfaceView()).setSecure(true);
        goImmersive();
        store = new Store(this);
        audio = getSystemService(AudioManager.class);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        bindViews();
        fx = new AudioFx(store.prefs);
        fixer = new SeekFixer(this, handler, new SeekFixer.Listener() {
            @Override public void progress(int percent) { prep("Preparing seeking... " + percent + "%", false); }
            @Override public void indexed(String key) {
                hidePrep.run();
                MediaItem m = exo == null ? null : exo.getCurrentMediaItem();
                if (m == null || !m.mediaId.equals(key)) return;
                exo.stop(); // keeps the position
                if (wanted > position() && position() < 10_000) exo.seekTo(wanted); // before, it could only begin at the beginning
                exo.prepare();
            }
            @Override public void noRoom(String key) {
                unfixable = key;
                prep("Not enough storage to prepare seeking", true);
            }
            @Override public void done(String key, File copy) {
                hidePrep.run();
                useCopy(key, copy);
            }
            @Override public void failed(String key) { cannotFix(key); }
        });
        brightness = store.is("keepBrightness", true) ? store.prefs.getFloat("brightness", -1f) : -1f;
        if (brightness >= 0) applyBrightness();
        aspect = store.prefs.getInt("aspect", 0);
        createPlayer();
        setSpeed(store.speed());
        if (store.orientation() != Store.MATCH_VIDEO) fitOrientation();
        else setRequestedOrientation(orientation(false)); // most videos are wide. Its own shape is not known yet
        store.prefs.registerOnSharedPreferenceChangeListener(settings);
        if (Build.VERSION.SDK_INT >= 29) Saver.listener = saveProgress;
        open(getIntent());
        if (state != null) {
            restore(state);
            if (state.getBoolean("many") && exo.getMediaItemCount() == 1) findQueue(getIntent().getData());
        }
    }

    /** Private videos only behind the PIN: another app could ask us to play one, and Android could bring this screen back by itself. */
    private boolean allowed(Uri uri) {
        if (secret()) return Vault.isOpen();
        if (!Vault.inside(this, uri)) return true;
        toast("Video not found");
        return false;
    }

    /** Against recording the screen, its sound included, and screenshots. The private player is always like this, but for the sound. */
    private void guard(boolean on) {
        if (on == guarded) return;
        guarded = on;
        showSaveAudio();
        exo.setAudioAttributes(sound(on), true);
        if (secret()) return;
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        SurfaceView s = (SurfaceView) playerView.getVideoSurfaceView();
        s.setSecure(on);
        if (s.getVisibility() != View.VISIBLE) return; // another view shows the video, see Picture
        s.setVisibility(View.GONE); // only a new surface takes it over
        handler.post(() -> { if (!picture.special()) s.setVisibility(View.VISIBLE); });
    }

    private static AudioAttributes sound(boolean guarded) {
        return new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .setAllowedCapturePolicy(guarded ? C.ALLOW_CAPTURE_BY_NONE : C.ALLOW_CAPTURE_BY_ALL).build();
    }

    /** "Share" puts the video in another place than "open with". */
    private static void unpack(Intent i) {
        if (!Intent.ACTION_SEND.equals(i.getAction()) || i.getData() != null) return;
        Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (u != null) i.setDataAndType(u, i.getType());
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        if (exo == null || exo.getCurrentMediaItem() == null) return;
        out.putString("video", exo.getCurrentMediaItem().mediaId);
        out.putBoolean("many", exo.getMediaItemCount() > 1);
        out.putString("list", getIntent().getStringExtra(EXTRA_LIST));
        out.putLong("at", position());
        out.putBoolean("play", wantsToPlay() || resumeOnStart);
        out.putFloat("speed", exo.getPlaybackParameters().speed);
        out.putInt("aspect", aspect);
        out.putLong("sleepAt", sleepAt);
        out.putBoolean("sleepAtEnd", sleepAtEnd);
        out.putBoolean("shuffle", exo.getShuffleModeEnabled());
    }

    private void restore(Bundle state) {
        if (!state.getBoolean("play", true)) exo.pause();
        if (!store.resumes()) exo.seekTo(place(state.getLong("at"))); // it was not written down
        setSpeed(state.getFloat("speed", 1f));
        aspect = state.getInt("aspect");
        applyAspect();
        sleepAt = state.getLong("sleepAt");
        long now = SystemClock.uptimeMillis();
        if (sleepAt < now || sleepAt > now + 90 * 60_000) sleepAt = 0; // over, or from before the phone was restarted
        else handler.postAtTime(sleepNow, sleepAt);
        sleepAtEnd(state.getBoolean("sleepAtEnd"));
        exo.setShuffleModeEnabled(state.getBoolean("shuffle"));
    }

    /** Android had closed the app in the background, and the list with it: go on with the folder of the video. */
    private void findQueue(Uri uri) {
        new Thread(() -> {
            List<Video> videos = new Novex(this).library(true);
            List<String> list = store.playlists().get(String.valueOf(getIntent().getStringExtra(EXTRA_LIST)));
            if (list != null) {
                videos.removeIf(v -> !list.contains(v.uri.toString()));
                videos.sort((a, b) -> Integer.compare(list.indexOf(a.uri.toString()), list.indexOf(b.uri.toString())));
            }
            long folder = 0;
            boolean found = false;
            for (Video v : videos) {
                if (!v.uri.equals(uri)) continue;
                folder = v.folderId;
                found = true;
            }
            if (!found) return; // a stream, or a deleted video
            long same = folder;
            if (list == null) {
                videos.removeIf(v -> v.folderId != same);
                Library.sort(videos, store.prefs.getInt("sort", 0));
            }
            handler.post(() -> {
                if (exo == null || exo.getMediaItemCount() != 1 || !exo.getCurrentMediaItem().mediaId.equals(uri.toString())) return;
                Library.queue = videos;
                readCredits();
                List<MediaItem> before = new ArrayList<>(), after = new ArrayList<>();
                List<MediaItem> to = before;
                for (Video v : videos) {
                    if (v.uri.equals(uri)) to = after;
                    else to.add(item(v.uri, v.name, null));
                }
                exo.addMediaItems(after);
                exo.addMediaItems(0, before);
                showArrows();
            });
        }).start();
    }

    private void showArrows() {
        boolean many = exo.getMediaItemCount() > 1;
        findViewById(R.id.prevBtn).setAlpha(many ? 1f : 0.35f);
        findViewById(R.id.nextBtn).setAlpha(many ? 1f : 0.35f);
    }

    private void setSpeed(float speed) {
        exo.setPlaybackSpeed(speed);
        speedBtn.setText(Util.speed(speed));
    }

    private void bindViews() {
        playerView = findViewById(R.id.playerView);
        frame = playerView.findViewById(androidx.media3.ui.R.id.exo_content_frame);
        controls = findViewById(R.id.controls);
        unlockBtn = findViewById(R.id.unlockBtn);
        title = findViewById(R.id.title);
        timeText = findViewById(R.id.timeText);
        durationText = findViewById(R.id.durationText);
        prepText = findViewById(R.id.prepText);
        osd = findViewById(R.id.osd);
        skipLeft = findViewById(R.id.skipLeft);
        skipRight = findViewById(R.id.skipRight);
        speedBtn = findViewById(R.id.speedBtn);
        decoderBtn = findViewById(R.id.decoderBtn);
        clock = findViewById(R.id.clock);
        seekBar = findViewById(R.id.seekBar);
        playBtn = findViewById(R.id.playBtn);

        // Keep the buttons clear of the camera hole. The system bars are hidden, so they take no room.
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.safeArea), (v, in) -> {
            // Also while the bars of the phone are hidden: they come together with our buttons, which would jump
            Insets i = Insets.max(in.getInsets(WindowInsetsCompat.Type.displayCutout()), in.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars()));
            v.setPadding(i.left, i.top, i.right, 0);
            edge = i.bottom;
            liftControls();
            return in;
        });

        liftControls();

        click(R.id.closeBtn, this::leave);
        click(R.id.playBtn, this::togglePlay);
        click(R.id.prevBtn, this::previous);
        click(R.id.nextBtn, this::next);
        click(R.id.rotateBtn, this::rotate);
        click(R.id.aspectBtn, this::nextAspect);
        click(R.id.pipBtn, this::enterPip);
        if (!pipSupported()) findViewById(R.id.pipBtn).setVisibility(View.GONE);
        click(R.id.saveAudioBtn, () -> {
            if (Build.VERSION.SDK_INT < 29 || !canSaveAudio()) return;
            if (Saver.busy()) osd("Still saving. To stop it: More options > Stop saving");
            else if (!seekable() && !fixer.busy()) osd("The audio of this video cannot be saved");
            else save(true);
        });
        click(R.id.lockBtn, () -> lock(true));
        click(R.id.decoderBtn, () -> setSoftware(!softwareDecoder, true));
        click(R.id.speedBtn, this::speedDialog);
        click(R.id.audioBtn, () -> trackDialog(C.TRACK_TYPE_AUDIO));
        click(R.id.subsBtn, () -> trackDialog(C.TRACK_TYPE_TEXT));
        click(R.id.moreBtn, this::moreDialog);
        click(R.id.durationText, () -> store.set("remaining", !store.is("remaining", false)));
        unlockBtn.setOnClickListener(v -> lock(false));

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int p, boolean user) {
                if (user && scrubbing) scrub(duration() * p / b.getMax());
                else if (user && !b.isPressed() && seekable()) exo.seekTo(place(Util.clamp(duration() * p / b.getMax(), 0, Math.max(0, duration() - 1000)))); // keyboard, TalkBack
            }
            @Override public void onStartTrackingTouch(SeekBar b) { scrubStart(); }
            @Override public void onStopTrackingTouch(SeekBar b) { scrubEnd(false); }
        });

        View layer = findViewById(R.id.touchLayer);
        gestures = new Gestures(layer, new Touches());
        layer.setOnTouchListener(gestures);

        subtitlePicker = registerForActivityResult(new ActivityResultContracts.OpenDocument() {
            // Not "the user is leaving": that would shrink the video to a small window.
            @NonNull @Override public Intent createIntent(@NonNull Context c, @NonNull String[] types) {
                return super.createIntent(c, types).addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION);
            }
        }, uri -> {
            Vault.away(false);
            if (uri != null) addSubtitle(uri);
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (gestures.locked) tapWhileLocked();
                else leave();
            }
        });
        SubtitleLook.apply(playerView.getSubtitleView(), store.prefs, false);
        applyTimes();
    }

    /** The user may not want to see how long a video is and how much of it is over. */
    private void applyTimes() {
        boolean hide = store.hideTimes();
        timeText.setVisibility(hide ? View.GONE : View.VISIBLE);
        durationText.setVisibility(hide ? View.GONE : View.VISIBLE);
        seekBar.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
        clock.setVisibility(store.is("clock", false) ? View.VISIBLE : View.GONE);
        shownSec = shownDuration = -1;
        if (exo != null) showTime(position());
    }

    /** Takes over a setting while a video is open. A null key: any of them. */
    private void changed(String key) {
        if (key == null) {
            for (String k : new String[] {"speed", "aspect", "orientation", "hideTimes", "night", "skipSilence", "repeat", "autoNext", "noisy", "background", "maxVolume",
                    "subSize", "audioLang", "light", "eq", "softwareDefault"}) changed(k);
            return;
        }
        switch (key) {
            case "speed":
                setSpeed(store.speed());
                break;
            case "aspect":
                aspect = store.prefs.getInt("aspect", 0);
                resetZoom();
                applyAspect();
                break;
            case "orientation":
                userRotated = false;
                fitOrientation();
                break;
            case "hideTimes":
            case "remaining":
            case "clock":
                applyTimes();
                break;
            case "night":
            case "ears":
            case "skipSilence":
                applySound();
                break;
            case "repeat":
                exo.setRepeatMode(store.prefs.getInt("repeat", Player.REPEAT_MODE_OFF));
                break;
            case "autoNext":
                pauseAtEnd();
                break;
            case "noisy":
                exo.setHandleAudioBecomingNoisy(store.is("noisy", true));
                break;
            case "background":
                if (background()) PlaybackService.attach(this, session);
                else if (session != null) PlaybackService.detach(session);
                updatePipParams();
                break;
            case "homePip":
                updatePipParams();
                break;
            case "maxVolume":
                volume = Math.min(volume, store.maxVolume() / 100f);
                fx.setBoost(Math.max(0f, volume - 1f));
                break;
            case "subSize":
            case "subColor":
            case "subPlace":
            case "subBold":
                SubtitleLook.apply(playerView.getSubtitleView(), store.prefs, false);
                break;
            case "audioLang":
            case "textLang":
                applyLanguages();
                break;
            case "light":
            case "contrast":
            case "colour":
                readColours();
                if (picture.apply(false)) later(repaint, 50);
                break;
            case "keepBrightness":
                if (store.is("keepBrightness", true)) break;
                brightness = -1;
                applyBrightness();
                break;
            case "eq":
                if (store.prefs.contains("eq")) fx.setEqualizer(store.is("eq", false));
                else fx.reset(); // all settings were reset: the bands too
                break;
            case "softwareDefault":
                MediaItem m = exo.getCurrentMediaItem();
                if (m != null && store.software(m.mediaId) != softwareDecoder) setSoftware(!softwareDecoder, false);
                break;
            default: // the others are read when they are needed
        }
    }

    private void applySound() {
        shaper.night = store.is("night", false);
        shaper.ears = store.prefs.getInt("ears", SoundShaper.STEREO);
        exo.setSkipSilenceEnabled(store.is("skipSilence", false));
    }

    private void applyLanguages() {
        exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon()
                .setPreferredAudioLanguage(store.prefs.getString("audioLang", null))
                .setPreferredTextLanguage(store.prefs.getString("textLang", null)).build());
    }

    private void readColours() {
        picture.light = store.prefs.getInt("light", 0);
        picture.contrast = store.prefs.getInt("contrast", 0);
        picture.colour = store.prefs.getInt("colour", 0);
    }

    private void toggleTimes() {
        boolean hide = !store.hideTimes();
        store.setHideTimes(hide);
    }

    private void click(int id, Runnable r) {
        findViewById(id).setOnClickListener(v -> {
            r.run();
            hideSoon();
        });
    }

    // ---------------------------------------------------------------- player

    private void createPlayer() {
        // "SW" puts the phone's software decoders first. Read each time a decoder is opened.
        MediaCodecSelector selector = (mime, secure, tunneling) -> {
            List<MediaCodecInfo> found = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling);
            if (!softwareDecoder || !mime.startsWith("video/")) return found;
            List<MediaCodecInfo> sorted = new ArrayList<>(found);
            sorted.sort((a, b) -> Boolean.compare(b.softwareOnly, a.softwareOnly));
            return sorted;
        };
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this) {
            @Override protected void buildVideoRenderers(@NonNull Context c, int mode, @NonNull MediaCodecSelector codecs, boolean fallback, @NonNull Handler h,
                    @NonNull VideoRendererEventListener l, long joiningMs, @NonNull ArrayList<Renderer> out) {
                out.add(video = new SteadyVideo(new MediaCodecVideoRenderer.Builder(c).setCodecAdapterFactory(getCodecAdapterFactory()).setMediaCodecSelector(codecs)
                        .setAllowedJoiningTimeMs(joiningMs).setEnableDecoderFallback(fallback).setEventHandler(h).setEventListener(l)
                        .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)));
            }

            @Override protected void buildTextRenderers(@NonNull Context c, @NonNull TextOutput output, @NonNull Looper looper, int mode, @NonNull ArrayList<Renderer> out) {
                out.add(delayedText = new DelayedText(new TextRenderer(output, looper)));
            }

            @Override protected AudioSink buildAudioSink(@NonNull Context c, boolean floats, boolean trackSpeed) {
                return delayedSound = new DelayedSound(new DefaultAudioSink.Builder(c).setEnableFloatOutput(floats)
                        .setEnableAudioTrackPlaybackParams(trackSpeed).setAudioProcessors(new AudioProcessor[] {shaper}).build());
            }
        };
        // FFmpeg only for sound the phone itself cannot decode (AC3, DTS ...)
        renderers.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON).setEnableDecoderFallback(true).setMediaCodecSelector(selector);
        // The decoder gets its data from a thread of its own. Media3 does this by itself from Android 12 on; before, videos with many pictures a second lost some.
        if (Build.VERSION.SDK_INT == 29 || Build.VERSION.SDK_INT == 30) renderers.forceEnableMediaCodecAsynchronousQueueing();
        exo = new ExoPlayer.Builder(this, renderers)
                // Media3 reads up to 144 MB ahead, more than half of the memory many phones give an app: 4K videos had it always tidying up.
                .setLoadControl(new DefaultLoadControl.Builder().setTargetBufferBytes((int) Math.min(64L << 20, Runtime.getRuntime().maxMemory() / 4)).build())
                .setMediaSourceFactory(new SubtitleSources(this, new DefaultMediaSourceFactory(
                        // many http links send the player on to https
                        SealedSource.factory(new DefaultDataSource.Factory(this, new DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true))), SeekIndex.extractors(new DefaultExtractorsFactory()
                        .setConstantBitrateSeekingEnabled(true).setConstantBitrateSeekingAlwaysEnabled(true))), () -> delayedText.delayUs))
                // pause for calls and other players, and when the headphones come out
                .setAudioAttributes(sound(false), true)
                .setHandleAudioBecomingNoisy(store.is("noisy", true))
                .setWakeMode(C.WAKE_MODE_LOCAL)
                .setSeekParameters(SeekParameters.EXACT)
                .build();
        applySound();
        playerView.setPlayer(exo);
        picture = new Picture(playerView, exo, video);
        readColours();
        exo.addListener(new Events());
        exo.addAnalyticsListener(new AnalyticsListener() {
            @Override public void onVideoDecoderInitialized(@NonNull EventTime t, @NonNull String name, long at, long took) { videoDecoder = name; }
        });
        exo.setVideoFrameMetadataListener((us, at, format, media) -> {
            frameUs = us;
            Runnable r = frameShown;
            if (r != null) handler.post(r);
        });
        fx.attach(exo.getAudioSessionId()); // the listener only hears about later changes
        // The languages chosen last time also count for the next videos.
        applyLanguages();
        exo.setRepeatMode(store.prefs.getInt("repeat", Player.REPEAT_MODE_OFF));
        if (secret()) return; // other apps and Bluetooth would read the name of the video from a session
        PendingIntent back = PendingIntent.getActivity(this, 0, new Intent(this, PlayerActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        session = new MediaSession.Builder(this, exo).setId("player" + sessions++).setSessionActivity(back).build();
    }

    private void open(Intent intent) {
        Uri uri = intent.getData();
        List<MediaItem> items = new ArrayList<>();
        int index = 0;
        // The queue lives in memory only, and only counts when our own library sent the video.
        if (intent.getBooleanExtra(EXTRA_QUEUE, false)) {
            for (Video v : Library.queue) {
                if (v.uri.equals(uri)) index = items.size();
                items.add(item(v.uri, v.name, null));
            }
            if (!items.isEmpty() && !items.get(index).mediaId.equals(uri.toString())) items.clear();
        }
        if (items.isEmpty()) items.add(item(uri, nameOf(uri), intent.getType()));
        loopA = loopB = C.TIME_UNSET;
        newSubtitle = null;
        stopScrub();
        settingsOf(items.get(index).mediaId); // before the player starts reading
        long from = startOf(items.get(index).mediaId);
        sentTo = C.TIME_UNSET;
        exo.setMediaItems(items, index, from > 0 ? place(from, true) : C.TIME_UNSET); // not 0: in a live stream that is its oldest part
        exo.prepare();
        exo.play();
        opened();
    }

    private MediaItem item(Uri uri, String name, String mime) {
        MediaItem.Builder b = new MediaItem.Builder().setUri(uri).setMediaId(uri.toString())
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(name).build());
        // Only streams need the type; for files the player looks inside, which is right more often.
        if (isWeb(uri)) b.setMimeType(Util.streamMime(mime));
        String[] sub = store.subtitle(uri.toString());
        if (sub != null) b.setSubtitleConfigurations(Collections.singletonList(subtitle(Uri.fromFile(new File(sub[0])), sub[2], sub[1])));
        return b.build();
    }

    private static MediaItem.SubtitleConfiguration subtitle(Uri uri, String name, String mime) {
        return new MediaItem.SubtitleConfiguration.Builder(uri).setMimeType(mime).setLabel(name)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT | C.SELECTION_FLAG_FORCED).build();
    }

    private static boolean isWeb(Uri u) { return u.getScheme() != null && u.getScheme().startsWith("http"); }

    private String nameOf(Uri uri) {
        if ("content".equals(uri.getScheme())) {
            try (Cursor c = getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
            } catch (RuntimeException ignored) {
                // some apps share a file without letting us ask its name
            }
        }
        return uri.getLastPathSegment() == null ? "Video" : uri.getLastPathSegment();
    }

    /** A video became the current one. */
    private void opened() {
        MediaItem m = exo.getCurrentMediaItem();
        if (m == null) return;
        guard(Sealed.known(Uri.parse(m.mediaId)) != null);
        unlockNext();
        title.setText(m.mediaMetadata.title);
        if (store.history() && !secret()) store.prefs.edit().putString("last", m.mediaId).apply();
        triedSoftware = triedSound = false;
        streamTry = netTry = 0;
        settingsOf(m.mediaId);
        List<MediaItem.SubtitleConfiguration> subs = m.localConfiguration.subtitleConfigurations;
        if (!subs.isEmpty()) newSubtitle = subs.get(0).label; // choose it before the ones inside the video
        shownSec = -1;
        lastSave = SystemClock.elapsedRealtime();
        readCredits();
        pauseAtEnd();
        showArrows();
        resetZoom();
        showTime(position());
    }

    /** SW and "sound off" only count for the video they were chosen for. */
    private void settingsOf(String key) {
        softwareDecoder = store.software(key);
        decoderBtn.setText(softwareDecoder ? "SW" : "HW");
        if (exo.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO)) disableTracks(C.TRACK_TYPE_AUDIO, false);
        delayedText.delayUs = store.subtitleDelay(key) * 1000;
        delayedSound.delayUs = store.soundDelay(key) * 1000;
        int turn = store.turn(key);
        boolean turned = turn != turn();
        picture.turn = turn & 3;
        picture.mirror = turn > 3;
        picture.apply(true);
        if (turned) turned();
        exo.setWakeMode(isWeb(Uri.parse(key)) ? C.WAKE_MODE_NETWORK : C.WAKE_MODE_LOCAL); // Wi-Fi must not sleep under a stream
    }

    /** How the picture is turned, as it is stored: quarters to the right, and 4 more when it is mirrored. */
    private int turn() { return picture.turn + (picture.mirror ? 4 : 0); }

    private void turned() {
        applyAspect();
        fitOrientation();
        updatePipParams();
    }

    private Video inQueue(String key) {
        for (Video v : Library.queue) if (v.uri.toString().equals(key)) return v;
        return null;
    }

    /** Where to begin: where it was left, or else after the intro of its folder. */
    private long startOf(String key) {
        long from = store.resumes() ? store.resumeFrom(key) : 0;
        Video v = inQueue(key);
        if (from > 0 || v == null) return from;
        long intro = store.intro(v.folderId);
        if (intro == 0 || intro * 2 > v.duration) return 0; // not in a short clip
        osd("Intro skipped, starting at " + Util.time(intro));
        return intro;
    }

    private void readCredits() {
        MediaItem m = exo.getCurrentMediaItem();
        Video v = m == null ? null : inQueue(m.mediaId);
        credits = v == null ? 0 : store.credits(v.folderId);
        tickedAt = -1;
    }

    /** False when the credits are the last thing to see. */
    private boolean skipCredits() {
        if (!exo.hasNextMediaItem() || exo.getRepeatMode() == Player.REPEAT_MODE_ONE || loopA != C.TIME_UNSET || sleepAtEnd || !autoNext()) return false;
        String key = exo.getCurrentMediaItem().mediaId;
        long dur = duration();
        exo.seekToNextMediaItem();
        store.savePosition(key, dur, dur); // it counts as watched to its end
        osd("Credits skipped");
        return true;
    }

    private boolean autoNext() { return store.prefs.getBoolean("autoNext", true); }

    /** Only where there is something to hold back: a pause at the end of the last video would need two presses to play it again. */
    private void pauseAtEnd() {
        exo.setPauseAtEndOfMediaItems(sleepAtEnd || !autoNext() && exo.getRepeatMode() != Player.REPEAT_MODE_ONE && exo.hasNextMediaItem());
    }

    private final class Events implements Player.Listener {
        @Override public void onPlaybackStateChanged(int s) {
            // Trying again, or another video. While the internet is tried again the message stays until it works.
            if (errorShown && s != Player.STATE_IDLE && (netTry == 0 || s != Player.STATE_BUFFERING)) {
                errorShown = false;
                hidePrep.run();
            }
            updatePipParams(); // no small window for a video that ended or failed
            if (s == Player.STATE_READY) {
                netTry = 0;
                if (scrubWaiting != C.TIME_UNSET) {
                    long to = scrubWaiting;
                    scrubWaiting = C.TIME_UNSET;
                    exo.seekTo(to);
                    return;
                }
                showTime(position());
                checkSeekable();
                if (guarded) keep();
            }
            if (s == Player.STATE_ENDED) {
                savePosition();
                setControls(true);
            }
            updatePlayIcon();
        }

        @Override public void onIsPlayingChanged(boolean playing) {
            handler.removeCallbacks(tick);
            if (playing) handler.post(tick);
        }

        // Not onIsPlayingChanged: that one also changes for every short buffering after a seek.
        @Override public void onPlayWhenReadyChanged(boolean play, int reason) {
            updatePlayIcon();
            updatePipParams();
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                if (!sleepAtEnd) prep("Video finished. Press play for the next one", true);
                sleepAtEnd(false);
            }
            if (play) {
                hideSoon();
            } else {
                savePosition();
                if (!gestures.locked) setControls(true);
            }
        }

        @Override public void onPositionDiscontinuity(@NonNull Player.PositionInfo from, @NonNull Player.PositionInfo to, int reason) {
            frameUs = C.TIME_UNSET;
            if (reason != Player.DISCONTINUITY_REASON_SILENCE_SKIP) tickedAt = -1; // whoever jumps into the credits wants to see them
            // Leaving a video, also from the notification: remember where it was.
            if (from.mediaItemIndex == to.mediaItemIndex || from.mediaItem == null || reason == Player.DISCONTINUITY_REASON_REMOVE) return;
            if (from.mediaItemIndex >= exo.getMediaItemCount()) return;
            long dur = exo.getCurrentTimeline().getWindow(from.mediaItemIndex, new Timeline.Window()).getDurationMs();
            store.savePosition(from.mediaItem.mediaId, from.positionMs, dur);
        }

        @Override public void onMediaItemTransition(MediaItem m, int reason) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED || m == null) return;
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return; // the same video: zoom, A-B, decoder all stay
            loopA = loopB = C.TIME_UNSET;
            stopScrub(); // the finger may still be dragging the video before
            newSubtitle = null;
            fixer.cancel();
            hidePrep.run();
            long from = startOf(m.mediaId);
            settingsOf(m.mediaId); // the delay of this video, not of the last one
            sentTo = C.TIME_UNSET; // that was in the last one
            if (from > 0) exo.seekTo(place(from));
            opened();
        }

        @Override public void onVideoSizeChanged(@NonNull VideoSize v) {
            fitOrientation();
            goImmersive();
            applyAspect();
            updatePipParams();
        }

        @Override public void onTracksChanged(@NonNull Tracks tracks) {
            showSaveAudio();
            if (newSubtitle != null) {
                for (Tracks.Group g : tracks.getGroups()) {
                    if (g.getType() != C.TRACK_TYPE_TEXT || !newSubtitle.equals(g.getTrackFormat(0).label)) continue;
                    newSubtitle = null;
                    exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon()
                            .setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), 0)).build());
                    break;
                }
            }
            // Without this the user only sees a black picture, or hears nothing, and does not know why.
            String missing = missing(tracks, C.TRACK_TYPE_VIDEO);
            if (missing != null) {
                prep("This phone has no decoder for this video (" + missing + ")", true);
            } else if ((missing = missing(tracks, C.TRACK_TYPE_AUDIO)) != null) {
                prep("This audio format is not supported (" + missing + ")", true);
            }
        }

        private String missing(Tracks tracks, int type) {
            if (!tracks.containsType(type) || tracks.isTypeSupported(type, true)) return null;
            for (Tracks.Group g : tracks.getGroups()) if (g.getType() == type) return String.valueOf(g.getTrackFormat(0).sampleMimeType);
            return null;
        }

        @Override public void onAudioSessionIdChanged(int id) { fx.attach(id); }

        @Override public void onRepeatModeChanged(int mode) {
            store.prefs.edit().putInt("repeat", mode).apply();
            pauseAtEnd();
        }

        @Override public void onShuffleModeEnabledChanged(boolean on) { pauseAtEnd(); }

        @Override public void onTimelineChanged(@NonNull Timeline t, int reason) { pauseAtEnd(); }

        @Override public void onPlayerError(@NonNull PlaybackException e) { failed(e); }
    }

    void failed(PlaybackException e) {
        MediaItem m = exo.getCurrentMediaItem();
        if (m == null || isFinishing()) return;
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (!(t instanceof Sealed.Locked) || isCopy(m)) continue;
            Sealed.Locked l = (Sealed.Locked) t;
            if (l.free) openFree(l.uri);
            else askPassword(l.uri);
            return;
        }
        // Not a video file, and the link does not say what it is: it may be a playlist.
        if (isWeb(Uri.parse(m.mediaId)) && streamTry < 2 && e.errorCode >= 3000 && e.errorCode < 4000) {
            replaceItem(m.buildUpon().setMimeType(streamTry++ == 0 ? MimeTypes.APPLICATION_M3U8 : MimeTypes.APPLICATION_MPD).build());
            return;
        }
        List<MediaItem.SubtitleConfiguration> subs = m.localConfiguration.subtitleConfigurations;
        if (!subs.isEmpty() && e.getCause() instanceof MergingMediaSource.IllegalMergeException) {
            toast("Subtitle files cannot be added to this stream");
            store.setSubtitle(m.mediaId, null, null, null);
            replaceItem(m.buildUpon().setSubtitleConfigurations(Collections.emptyList()).build());
            return;
        }
        if (!subs.isEmpty() && (e.errorCode >= 3000 && e.errorCode < 4000 || !new File(subs.get(0).uri.getPath()).exists())) {
            // Most likely the added subtitle file (bad, or Android emptied the cache): go on without it.
            toast("The subtitle file is damaged");
            store.setSubtitle(m.mediaId, null, null, null);
            MediaItem.Builder without = m.buildUpon().setSubtitleConfigurations(Collections.emptyList());
            if (isWeb(Uri.parse(m.mediaId))) { // its type may have been guessed because of the bad subtitles
                without.setMimeType(null);
                streamTry = 0;
            }
            replaceItem(without.build());
            return;
        }
        if (isCopy(m)) { // the repaired copy is gone or bad: back to the original file
            // Gone (another file's copy took its place): it may be made again. Bad: do not try again.
            if (new File(m.localConfiguration.uri.getPath()).exists()) unfixable = m.mediaId;
            replaceUri(Uri.parse(m.mediaId));
            return;
        }
        if (e.errorCode >= 3000 && e.errorCode < 4000 && SeekIndex.has(Uri.parse(m.mediaId))) { // perhaps because of our index
            SeekIndex.drop(Uri.parse(m.mediaId));
            exo.prepare();
            return;
        }
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) { // paused too long: on with what is live now
            exo.seekToDefaultPosition();
            exo.prepare();
            return;
        }
        // Android may take the decoder away (going to the background, another app needs it). Not the
        // file's fault: go on from the same place. Not again and again, or a really broken file would loop.
        boolean passing = e.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
                || e.errorCode == PlaybackException.ERROR_CODE_UNSPECIFIED || e.errorCode == PlaybackException.ERROR_CODE_TIMEOUT
                || e.errorCode == PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK;
        long now = SystemClock.elapsedRealtime();
        if (passing && (lastRecovery == 0 || now - lastRecovery > 10_000)) {
            lastRecovery = now;
            exo.prepare();
            return;
        }
        boolean decoder = e.errorCode >= 4000 && e.errorCode < 5000;
        // The sound's decoder failed: another decoder for the picture would not help. Once more, then without sound.
        Format f = e instanceof ExoPlaybackException ? ((ExoPlaybackException) e).rendererFormat : null;
        if (decoder && f != null && MimeTypes.isAudio(f.sampleMimeType)) {
            if (triedSound) {
                disableTracks(C.TRACK_TYPE_AUDIO, true);
                prep("The audio of this video could not be played", true);
            }
            triedSound = true;
            exo.prepare();
            return;
        }
        if (decoder && !softwareDecoder && !triedSoftware) {
            triedSoftware = true;
            setSoftware(true, false);
            return;
        }
        boolean noNet = isWeb(Uri.parse(m.mediaId)) && (e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT);
        if (noNet && exo.getPlayWhenReady() && netTry < 24) { // about two minutes
            prep("No connection. Trying again...", false);
            errorShown = true;
            later(retryNet, RETRY_MS);
            return;
        }
        netTry = 0;
        String why;
        if (e.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) why = "File not found. It may have been deleted";
        else if (e.errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION) why = "No permission to open this file";
        else if (e.errorCode >= 2000 && e.errorCode < 3000) why = isWeb(Uri.parse(m.mediaId)) ? "Problem with the connection or the link" : "The file could not be read";
        else if (e.errorCode >= 3000 && e.errorCode < 4000) why = "The file is damaged or its format is not supported";
        else if (decoder) why = "This phone has no decoder for this video";
        else why = "This video could not be played";
        prep(why + "\n" + e.getErrorCodeName(), false); // stays: a black screen explains nothing
        errorShown = true;
        if (!gestures.locked) setControls(true);
    }

    /** A Novex-only video without a password. Only now, so that nothing of it is seen before guard(). */
    private void openFree(Uri uri) {
        new Thread(() -> {
            String wrong = unlock(uri, null);
            handler.post(() -> {
                if (exo == null || isFinishing() || exo.getPlaybackState() != Player.STATE_IDLE) return;
                if (wrong != null) {
                    prep(wrong, false);
                    errorShown = true;
                    if (!gestures.locked) setControls(true);
                    return;
                }
                guard(Sealed.known(Uri.parse(exo.getCurrentMediaItem().mediaId)) != null);
                exo.prepare();
            });
        }).start();
    }

    /** Null when it is open now, or else why not. Slow with a password. */
    private String unlock(Uri uri, String password) {
        try {
            Sealed.unlock(getApplicationContext(), uri, password);
            return null;
        } catch (Sealed.Refused e) {
            return e.getMessage();
        } catch (IOException e) {
            return "The file could not be read";
        }
    }

    /** So the next one begins without a stop. It would also work without this: see failed(). */
    private void unlockNext() {
        int i = exo.getNextMediaItemIndex();
        if (i == C.INDEX_UNSET) return;
        Uri next = Uri.parse(exo.getMediaItemAt(i).mediaId);
        if (Novex.here(this, next) && Sealed.known(next) == null) new Thread(() -> unlock(next, null)).start();
    }

    /** One that came from another app goes into "Novex videos", or it could not be found again. */
    private void keep() {
        MediaItem m = exo.getCurrentMediaItem();
        Uri uri = Uri.parse(m.mediaId);
        Sealed s = Sealed.known(uri);
        if (s == null || secret() || m.mediaId.equals(keeping)) return;
        boolean here = Novex.here(this, uri);
        if (!here && !store.is("keepNovex", true)) return;
        keeping = m.mediaId;
        Format f = exo.getVideoFormat();
        if (here) {
            new Novex(this).learn(uri, duration(), f == null ? 0 : f.width, f == null ? 0 : f.height);
            return;
        }
        new Novex(this).keep(uri, s, Util.fileName(Sealed.plain(String.valueOf(title.getText()))), duration(), f == null ? 0 : f.width, f == null ? 0 : f.height, () -> {
            if (exo == null || isDestroyed()) return;
            savePosition();
            osd("Saved in \"Novex videos\"");
        });
    }

    /** A Novex-only video. Without the password the player stands still, and "play" asks again. */
    private void askPassword(Uri uri) {
        prep("This video needs a password. Press play to type it in", false);
        errorShown = true;
        EditText e = new EditText(this);
        e.setHint("Password");
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        FrameLayout box = new FrameLayout(this);
        int p = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(p, p / 2, p, 0);
        box.addView(e);
        AlertDialog d = show(new AlertDialog.Builder(this).setTitle("Novex-only video").setMessage("Type the password of this video").setView(box)
                .setPositiveButton("Play", null).setNegativeButton("Cancel", null));
        d.setCanceledOnTouchOutside(false);
        Button ok = d.getButton(AlertDialog.BUTTON_POSITIVE);
        ok.setOnClickListener(v -> { // stays open until the password is right
            String typed = e.getText().toString();
            if (Sealed.tidy(typed).isEmpty()) return;
            ok.setEnabled(false);
            d.setMessage("Checking...");
            new Thread(() -> {
                String wrong = unlock(uri, typed);
                handler.post(() -> unlocked(d, uri, wrong));
            }).start();
        });
        e.requestFocus();
    }

    private void unlocked(AlertDialog d, Uri uri, String wrong) {
        if (exo == null || isFinishing()) {
            Sealed.forget();
            return;
        }
        if (!d.isShowing()) return; // cancelled meanwhile, or another video was opened
        if (wrong != null) {
            d.setMessage(wrong);
            d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
            return;
        }
        closeDialog();
        guard(true);
        exo.prepare();
        exo.play(); // also after a look into another app for the password
    }

    private boolean guest; // opened from another app, and not left since

    private static boolean foreign(Intent i) { return !i.hasExtra(EXTRA_QUEUE); }

    /** Back to where the user came from. Android puts the player on top of an open library, which would then come up instead of WhatsApp. */
    private void leave() {
        if (guest && !isTaskRoot()) moveTaskToBack(true);
        finish();
    }

    /** The next time the password is needed again. */
    @Override public void finish() {
        Sealed.forget();
        super.finish();
    }

    private boolean wantsToPlay() {
        return exo != null && exo.getPlayWhenReady() && exo.getPlaybackState() != Player.STATE_ENDED && exo.getPlaybackState() != Player.STATE_IDLE;
    }

    private long duration() { return exo == null || exo.getDuration() == C.TIME_UNSET ? 0 : exo.getDuration(); }

    private void togglePlay() {
        if (exo == null) return;
        if (wantsToPlay()) {
            exo.pause();
            return;
        }
        if (exo.getPlaybackState() == Player.STATE_IDLE) exo.prepare(); // try again after an error
        if (exo.getPlaybackState() == Player.STATE_ENDED) exo.seekTo(0);
        exo.play();
    }

    private void next() {
        if (exo.hasNextMediaItem()) {
            savePosition();
            exo.seekToNextMediaItem();
            exo.prepare();
        } else {
            osd("This is the last video");
        }
    }

    /** Like every player: first back to the start, then to the video before. */
    private void previous() {
        if (position() > 5000 && exo.isCurrentMediaItemSeekable()) {
            exo.seekTo(0);
        } else if (exo.hasPreviousMediaItem()) {
            savePosition();
            exo.seekToPreviousMediaItem();
            exo.prepare();
        } else {
            osd("This is the first video");
        }
    }

    private void savePosition() {
        if (exo == null || exo.getCurrentMediaItem() == null || duration() <= 0 || exo.isCurrentMediaItemLive()) return;
        lastSave = SystemClock.elapsedRealtime();
        String key = exo.getCurrentMediaItem().mediaId;
        store.savePosition(key, position(), duration());
        Uri twin = guarded ? Novex.twin(Uri.parse(key)) : null;
        if (twin != null) store.savePosition(twin.toString(), position(), duration());
    }

    private void setSoftware(boolean on, boolean byUser) {
        softwareDecoder = on;
        // Not for every video: one touch on "HW" by mistake made all of them slow from then on.
        if (byUser && exo.getCurrentMediaItem() != null) store.setSoftware(exo.getCurrentMediaItem().mediaId, on);
        decoderBtn.setText(on ? "SW" : "HW");
        osd(on ? "Software decoder (this video only)" : "Hardware decoder");
        exo.stop(); // keeps the position; the decoder is chosen again on prepare
        exo.prepare();
    }

    // ---------------------------------------------------------------- files that cannot seek

    private void checkSeekable() {
        MediaItem m = exo.getCurrentMediaItem();
        if (m == null || exo.isCurrentMediaItemSeekable() || fixer.busy() || isCopy(m) || m.mediaId.equals(unfixable)) return;
        Uri uri = Uri.parse(m.mediaId);
        if (isWeb(uri)) return;
        Sealed s = Sealed.known(uri); // then the copy is encrypted, too
        if (fixer.ready(m.mediaId) && (s == null || s.unlock(fixer.copyFor(m.mediaId)))) useCopy(m.mediaId, fixer.copyFor(m.mediaId));
        else {
            wanted = store.resumes() ? store.resumeFrom(m.mediaId) : 0;
            fixer.start(m.mediaId, uri, s);
        }
    }

    private boolean isCopy(MediaItem m) {
        return m.localConfiguration != null && !m.localConfiguration.uri.toString().equals(m.mediaId);
    }

    private void useCopy(String key, File copy) {
        MediaItem m = exo == null ? null : exo.getCurrentMediaItem();
        if (m != null && m.mediaId.equals(key)) replaceUri(Uri.fromFile(copy));
    }

    private void cannotFix(String key) {
        unfixable = key;
        prep("Seeking is not possible in this video", true);
    }

    private void replaceUri(Uri uri) {
        MediaItem m = exo.getCurrentMediaItem();
        if (m != null) replaceItem(m.buildUpon().setUri(uri).build());
    }

    /** Swaps the current item without losing the place or the play state. */
    private void replaceItem(MediaItem m) {
        int i = exo.getCurrentMediaItemIndex();
        boolean ended = exo.getPlaybackState() == Player.STATE_ENDED;
        long pos = ended ? 0 : position();
        if (ended) exo.pause(); // it had finished: wait at the start instead of playing past the end
        exo.replaceMediaItem(i, m);
        exo.seekTo(i, pos > 0 ? pos : C.TIME_UNSET); // see open()
        exo.prepare();
    }

    // ---------------------------------------------------------------- seeking

    private boolean seekable() {
        if (exo != null && exo.isCurrentMediaItemSeekable() && duration() > 0) return true;
        if (fixer.busy()) toast("Seeking is being prepared. Please wait");
        return false;
    }

    private boolean scrubStart() {
        if (!seekable()) return false;
        scrubbing = true;
        scrubFrom = scrubTo = position();
        exo.setSeekParameters(SeekParameters.CLOSEST_SYNC); // key frames only: quick pictures while dragging
        exo.setVolume(0); // or every seek lets out a scrap of sound
        handler.removeCallbacks(hideControls);
        return true;
    }

    private void scrub(long to) {
        if (!scrubbing) return;
        scrubTo = Util.clamp(to, 0, Math.max(0, duration() - 1000)); // not onto the end: that starts the next video
        showTime(scrubTo);
        long diff = scrubTo - scrubFrom;
        osd((store.hideTimes() ? "" : Util.time(scrubTo) + "\n") + "[" + (diff < 0 ? "-" : "+") + Util.time(Math.abs(diff)) + "]");
        // One seek at a time: a newer place waits until the picture of the last one is there.
        if (exo.getPlaybackState() == Player.STATE_BUFFERING) scrubWaiting = scrubTo;
        else exo.seekTo(scrubTo);
    }

    private void scrubEnd(boolean cancelled) {
        if (!scrubbing) {
            shownSec = -1;
            if (exo != null) showTime(position());
            seekBar.post(() -> { if (exo != null) showTime(position()); }); // it still counts as pressed now
            return;
        }
        stopScrub();
        exo.seekTo(place(cancelled ? scrubFrom : scrubTo));
        hideSoon();
    }

    private void stopScrub() {
        if (!scrubbing) return;
        scrubbing = false;
        scrubWaiting = C.TIME_UNSET;
        exo.setSeekParameters(SeekParameters.EXACT);
        exo.setVolume(1);
        hideOsd.run();
    }

    private long skipMs() { return store.skipSeconds() * 1000L; }

    private void skip(boolean forward) {
        if (!seekable()) return;
        long now = SystemClock.uptimeMillis();
        if (now - skipAt > 900 || (skipSum > 0) != forward) skipSum = 0;
        skipAt = now;
        long step = forward ? skipMs() : -skipMs();
        skipSum += step;
        long pos = position();
        exo.seekTo(place(Util.clamp(pos + step, 0, Math.max(pos, duration() - 1000)))); // not onto the end: that starts the next video
        TextView on = forward ? skipRight : skipLeft;
        (forward ? skipLeft : skipRight).setVisibility(View.GONE);
        on.setText(forward ? skipSum / 1000 + "s »" : "« " + -skipSum / 1000 + "s");
        on.setVisibility(View.VISIBLE);
        later(hideSkips, 800);
    }

    // ---------------------------------------------------------------- touch

    private final class Touches implements Gestures.Actions {
        @Override public void tap() {
            if (gestures.locked) tapWhileLocked();
            else if (controls.getVisibility() == View.VISIBLE) setControls(false);
            else { setControls(true); hideSoon(); }
        }

        @Override public void doubleTap(float x) {
            boolean seeks = store.touch("doubleTap");
            if (seeks && x < 0.35f) skip(false);
            else if (seeks && x > 0.65f) skip(true);
            else togglePlay();
        }

        @Override public boolean holdStart() {
            if (exo == null || !exo.isPlaying() || !store.touch("hold")) return false;
            speedBeforeHold = exo.getPlaybackParameters().speed;
            float fast = Math.max(store.holdSpeed(), Math.min(4f, speedBeforeHold * 1.5f)); // never slower than now
            exo.setPlaybackSpeed(fast);
            osd(Util.speed(fast) + " »");
            handler.removeCallbacks(hideOsd);
            return true;
        }

        @Override public void holdEnd() {
            if (exo != null) exo.setPlaybackSpeed(speedBeforeHold);
            hideOsd.run();
        }

        @Override public void brightness(float d) {
            if (!store.touch("brightness")) return;
            if (brightness < 0) {
                brightness = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128) / 255f;
            }
            brightness = Util.clamp(brightness + d * 1.3f, 0.01f, 1f);
            applyBrightness();
            osd("Brightness " + Math.round(brightness * 100) + "%");
        }

        private long volumeAt;

        @Override public void volume(float d) {
            if (!store.touch("volume")) return;
            int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            long now = SystemClock.uptimeMillis();
            // A new swipe starts from the phone's volume: the side keys may have changed it.
            if (now - volumeAt > 700) {
                float phone = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) max;
                if (volume <= 1f || phone < 1f) volume = phone;
            }
            volumeAt = now;
            volume = Util.clamp(volume + d * 1.5f, 0f, store.maxVolume() / 100f);
            int step = Math.round(Math.min(1f, volume) * max);
            try {
                if (step != audio.getStreamVolume(AudioManager.STREAM_MUSIC)) audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0);
            } catch (SecurityException ignored) {
                // Do Not Disturb does not allow it
            }
            fx.setBoost(Math.max(0f, volume - 1f));
            osd((volume > 1f ? "Volume boost " : "Volume ") + Math.round(volume * 100) + "%");
        }

        @Override public boolean seekStart() { return store.touch("seek") && scrubStart(); }

        // A full swipe across is as much as the settings say, or the whole video when it is shorter.
        @Override public void seekMove(float part) { scrub(scrubFrom + (long) (part * Math.min(store.swipeSeconds() * 1000L, duration()))); }

        @Override public void seekEnd(boolean cancelled) { scrubEnd(cancelled); }

        @Override public void zoom(float factor, float dx, float dy) {
            if (!store.touch("zoom")) return;
            zoom = Util.clamp(zoom * factor, 0.5f, 6f);
            float maxX = Math.max(0, frame.getWidth() * (zoom - 1) / 2), maxY = Math.max(0, frame.getHeight() * (zoom - 1) / 2);
            frame.setScaleX(zoom);
            frame.setScaleY(zoom);
            frame.setTranslationX(Util.clamp(frame.getTranslationX() + dx, -maxX, maxX));
            frame.setTranslationY(Util.clamp(frame.getTranslationY() + dy, -maxY, maxY));
            osd(Math.round(zoom * 100) + "%");
        }
    }

    private void applyBrightness() {
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.screenBrightness = brightness;
        getWindow().setAttributes(p);
    }

    private void resetZoom() {
        zoom = 1f;
        frame.setScaleX(1f);
        frame.setScaleY(1f);
        frame.setTranslationX(0);
        frame.setTranslationY(0);
    }

    private void nextAspect() {
        aspect = (aspect + 1) % ASPECTS.length;
        resetZoom();
        applyAspect();
        osd(ASPECTS[aspect]);
    }

    /** Width to height as it is seen, 0 when not known yet. */
    private float ratio() {
        VideoSize v = exo.getVideoSize();
        float r = v.width == 0 || v.height == 0 ? 0 : v.width * v.pixelWidthHeightRatio / v.height;
        return r > 0 && picture.onItsSide() ? 1 / r : r;
    }

    private void applyAspect() {
        playerView.setResizeMode(aspect == 1 ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                : aspect == 2 ? AspectRatioFrameLayout.RESIZE_MODE_FILL : AspectRatioFrameLayout.RESIZE_MODE_FIT);
        frame.setAspectRatio(aspect == 3 ? 16 / 9f : aspect == 4 ? 4 / 3f : ratio());
    }

    private void lock(boolean on) {
        gestures.locked = on;
        if (on) {
            setControls(false);
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LOCKED);
            tapWhileLocked();
        } else {
            hideUnlock.run();
            boolean tall = getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
            setRequestedOrientation(orientation(tall));
            fitOrientation(); // another video may have started meanwhile
            setControls(true);
            hideSoon();
        }
    }

    private void tapWhileLocked() {
        unlockBtn.setVisibility(View.VISIBLE);
        later(hideUnlock, 2500);
    }

    /** Turns with the phone only when auto-rotate is on. */
    private static int orientation(boolean tall) {
        return tall ? ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE;
    }

    private void fitOrientation() {
        int fixed = store.orientation();
        if (fixed != Store.MATCH_VIDEO) {
            if (!userRotated && !gestures.locked && !inPip) setRequestedOrientation(fixed == Store.LIKE_PHONE ? ActivityInfo.SCREEN_ORIENTATION_USER : orientation(fixed == Store.PORTRAIT));
            return;
        }
        float r = ratio();
        if (r == 0 || userRotated || gestures.locked || inPip) return;
        setRequestedOrientation(orientation(r < 1));
    }

    private OrientationEventListener turning;
    private boolean rotatedTall;

    private void rotate() {
        userRotated = true;
        rotatedTall = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        setRequestedOrientation(orientation(rotatedTall));
        turning.enable();
    }

    /** After the button the screen stays, until the phone is held the same way: from then on turning it counts again. */
    void held(int degrees) {
        if (!userRotated || store.orientation() != Store.LIKE_PHONE) {
            turning.disable();
            return;
        }
        if (gestures.locked || inPip || playerView.getDisplay() == null || Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0) == 0) return;
        boolean tallByNature = (getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT) == (playerView.getDisplay().getRotation() % 2 == 0);
        if (!heldLike(rotatedTall, degrees, tallByNature)) return;
        userRotated = false;
        turning.disable();
        fitOrientation();
    }

    /** Degrees count from the way the device was built to be held: upright for phones, lying for many tablets. */
    static boolean heldLike(boolean tall, int degrees, boolean tallByNature) {
        int off = Math.min(degrees % 180, 180 - degrees % 180); // 0 to 90
        return tall == tallByNature ? off < 30 : off > 60;
    }

    // ---------------------------------------------------------------- what is on the screen

    /** One waiting run at most, counted from now. */
    private void later(Runnable r, long ms) {
        handler.removeCallbacks(r);
        handler.postDelayed(r, ms);
    }

    private void hideSoon() { later(hideControls, store.hideAfter()); }

    private void setControls(boolean show) {
        if (show && (inPip || gestures.locked)) return;
        if (!show) handler.removeCallbacks(hideControls);
        controls.setVisibility(show ? View.VISIBLE : View.GONE);
        goImmersive();
        SubtitleView subs = playerView.getSubtitleView();
        if (subs != null) { // above the seek bar
            float covered = findViewById(R.id.bottomBar).getPaddingBottom() + 96 * getResources().getDisplayMetrics().density;
            subs.setTranslationY(show ? Math.min(0, subs.getHeight() * SubtitleLook.place(store.prefs) / 100f - covered) : 0);
        }
        if (show && exo != null && !scrubbing) showTime(position());
    }

    private void showTime(long pos) {
        long dur = duration();
        if (dur > 0) pos = Math.min(pos, dur); // a moved sound can go on a little longer
        if (!seekBar.isPressed()) seekBar.setProgress(dur <= 0 ? 0 : (int) (pos * seekBar.getMax() / dur));
        if (dur != shownDuration) {
            shownDuration = dur;
            shownSec = -1;
            durationText.setText(Util.time(dur));
        }
        if (pos / 1000 == shownSec) return;
        shownSec = pos / 1000;
        timeText.setText(Util.time(pos));
        if (dur > 0 && store.is("remaining", false)) durationText.setText("-" + Util.time((dur / 1000 - pos / 1000) * 1000)); // both times together are the length
    }

    private void updatePlayIcon() {
        boolean pause = wantsToPlay();
        playerView.setKeepScreenOn(pause); // a paused video may let the screen go dark
        if (pause == playIconIsPause) return;
        playIconIsPause = pause;
        playBtn.setImageResource(pause ? R.drawable.ic_pause : R.drawable.ic_play);
    }

    private void osd(String s) {
        osd.setText(s);
        osd.setVisibility(View.VISIBLE);
        later(hideOsd, 900);
    }

    private void prep(String s, boolean hideLater) {
        prepText.setText(s);
        prepText.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hidePrep);
        if (hideLater) handler.postDelayed(hidePrep, 4500);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    /**
     * The time and the buttons of the phone (back, home, recent) come and go with our own, so that a tap is enough to leave.
     * With a wide video on an upright phone they stay: there is room.
     */
    private void goImmersive() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        boolean room = exo != null && ratio() > 1 && getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
        if (room || controls == null || controls.getVisibility() == View.VISIBLE) c.show(WindowInsetsCompat.Type.systemBars());
        else c.hide(WindowInsetsCompat.Type.systemBars());
    }

    // ---------------------------------------------------------------- dialogs

    /** One dialog at a time, and none left over the small window. */
    private AlertDialog show(AlertDialog.Builder b) {
        closeDialog();
        AlertDialog d = b.create();
        if (secret()) d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
        dialog = d;
        return d;
    }

    private Panel panel(String title) { return new Panel(this, title, true); }

    private void show(Panel p) {
        closeDialog();
        if (secret()) p.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog = p;
        p.show();
    }

    @Override public void onConfigurationChanged(@NonNull Configuration c) {
        super.onConfigurationChanged(c);
        liftControls();
        goImmersive();
        if (dialog instanceof Panel && dialog.isShowing()) ((Panel) dialog).place();
    }

    /** At the very edge the buttons are hard to reach. An upright phone has a lot of room under them, a turned one only a little. */
    private void liftControls() {
        float dp = getResources().getDisplayMetrics().density;
        int tall = getResources().getConfiguration().screenHeightDp;
        int up = (int) Math.max(tall < 500 ? tall * 0.07f : Math.min(tall * 0.11f, 92), edge / dp + 8);
        View bar = findViewById(R.id.bottomBar), shade = findViewById(R.id.bottomShade);
        if (bar.getPaddingBottom() == (int) (up * dp)) return;
        bar.setPadding(bar.getPaddingLeft(), 0, bar.getPaddingRight(), (int) (up * dp));
        shade.getLayoutParams().height = (int) ((144 + up) * dp);
        shade.requestLayout();
    }

    private void openSettings() {
        // Not "the user is leaving": that would shrink the video to a small window.
        startActivity(new Intent(this, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION));
    }

    private void closeDialog() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    private void pick(String heading, String[] names, int checked, java.util.function.IntConsumer chosen) {
        show(new AlertDialog.Builder(this).setTitle(heading).setSingleChoiceItems(names, checked, (d, i) -> {
            d.dismiss();
            chosen.accept(i);
        }));
    }

    private void speedDialog() {
        String[] names = new String[SettingsActivity.SPEEDS.length];
        int now = -1;
        for (int i = 0; i < SettingsActivity.SPEEDS.length; i++) {
            names[i] = Util.speed(SettingsActivity.SPEEDS[i]);
            if (SettingsActivity.SPEEDS[i] == exo.getPlaybackParameters().speed) now = i;
        }
        pick("Playback speed", names, now, i -> {
            setSpeed(SettingsActivity.SPEEDS[i]);
        });
    }

    private void trackDialog(int type) {
        boolean text = type == C.TRACK_TYPE_TEXT;
        Panel p = panel(text ? "Subtitles" : "Audio");
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        names.add("Off");
        acts.add(() -> {
            if (text) rememberLanguage(type, null);
            disableTracks(type, true);
        });
        int checked = 0;
        DefaultTrackNameProvider namer = new DefaultTrackNameProvider(getResources());
        for (Tracks.Group g : exo.getCurrentTracks().getGroups()) {
            if (g.getType() != type) continue;
            for (int t = 0; t < g.length; t++) {
                Format f = g.getTrackFormat(t);
                int track = t;
                if (g.isTrackSelected(t)) checked = names.size();
                boolean nameless = text && f.label == null && (f.language == null || f.language.equals(C.LANGUAGE_UNDETERMINED));
                String name = nameless ? "Subtitle " + names.size() : namer.getTrackName(f); // or it says "Unknown (und)"
                names.add((f.label != null && !name.contains(f.label) ? f.label + " - " : "") + name + (g.isTrackSupported(t) ? "" : "  (not supported)"));
                acts.add(() -> {
                    if (f.language != null && !f.language.equals(C.LANGUAGE_UNDETERMINED)) rememberLanguage(type, f.language);
                    exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon()
                            .setTrackTypeDisabled(type, false)
                            .setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), track)).build());
                });
            }
        }
        p.rows.section("Track");
        for (int i = 0; i < names.size(); i++) p.rows.radio(names.get(i), i == checked, acts.get(i));
        if (text) subtitleRows(p.rows);
        else if (names.size() > 1) soundRows(p.rows);
        show(p);
    }

    private void soundRows(Options o) {
        o.section("Sound");
        o.row(R.drawable.op_equalizer, "Equalizer", store.is("eq", false) ? "On" : "Off", this::equalizerDialog);
        o.row(R.drawable.op_delay, "Audio delay", delayedSound.delayUs == 0 ? "None" : Util.delay(delayedSound.delayUs / 1000), this::soundDelayDialog);
        o.toggle(R.drawable.op_night, "Night mode", "Quiet voices louder, loud bangs softer", shaper.night, on -> store.set("night", on));
        o.row(R.drawable.op_ears, "Channels", null, EARS[shaper.ears], () -> pick("Channels", EARS, shaper.ears, i -> store.set("ears", i)));
        o.toggle(R.drawable.op_silence, "Skip silence", "Silent parts are left out", exo.getSkipSilenceEnabled(), on -> store.set("skipSilence", on));
    }

    private void subtitleRows(Options o) {
        o.section("Subtitle file");
        o.row(R.drawable.op_file, "Open subtitle file", "srt, vtt, ass, ssa, ttml", null, () -> {
            try {
                Vault.away(true);
                subtitlePicker.launch(new String[] {"*/*"});
            } catch (ActivityNotFoundException e) {
                Vault.away(false);
                toast("No file picker app on this phone");
            }
        });
        MediaItem m = exo.getCurrentMediaItem();
        if (m != null && !m.localConfiguration.subtitleConfigurations.isEmpty()) o.row(R.drawable.op_delete, "Remove added subtitle file", null, this::removeSubtitle);
        o.section("Appearance");
        o.row(R.drawable.op_size, "Text size", SubtitleLook.SIZES[store.prefs.getInt("subSize", 1)], () -> choose("Text size", SubtitleLook.SIZES, "subSize", 1));
        o.row(R.drawable.op_palette, "Color", SubtitleLook.COLORS[store.prefs.getInt("subColor", 0)], () -> choose("Color", SubtitleLook.COLORS, "subColor", 0));
        o.toggle(R.drawable.op_bold, "Bold text", null, store.is("subBold", false), on -> store.set("subBold", on));
        o.row(R.drawable.op_place, "Position", SubtitleLook.placeName(SubtitleLook.place(store.prefs)), this::subtitlePlaceDialog);
        o.section("Timing");
        o.row(R.drawable.op_delay, "Subtitle delay", delayedText.delayUs == 0 ? "None" : Util.delay(delayedText.delayUs / 1000), this::subtitleDelayDialog);
    }

    /** One of a few, remembered under the key. */
    private void choose(String heading, String[] names, String key, int normal) {
        pick(heading, names, store.prefs.getInt(key, normal), i -> store.set(key, i));
    }

    private void rememberLanguage(int type, String language) {
        boolean text = type == C.TRACK_TYPE_TEXT;
        store.prefs.edit().putString(text ? "textLang" : "audioLang", language).apply();
        TrackSelectionParameters.Builder b = exo.getTrackSelectionParameters().buildUpon();
        exo.setTrackSelectionParameters((text ? b.setPreferredTextLanguage(language) : b.setPreferredAudioLanguage(language)).build());
    }

    private void disableTracks(int type, boolean off) {
        exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(type, off).build());
    }

    private void addSubtitle(Uri uri) {
        String name = nameOf(uri), mime = Util.subtitleMime(name);
        MediaItem m = exo == null ? null : exo.getCurrentMediaItem();
        if (m == null) return;
        if (mime == null) {
            toast("Only srt, vtt, ass, ssa and ttml files are supported");
            return;
        }
        String key = m.mediaId;
        new Thread(() -> { // the file may come from the internet (Drive)
            Uri copy = Subtitles.toUtf8(this, uri, name);
            handler.post(() -> {
                addSubtitle(key, copy, name, mime);
            });
        }).start();
    }

    void addSubtitle(String key, Uri copy, String name, String mime) {
        if (copy != null) store.setSubtitle(key, copy.getPath(), mime, name); // there again next time
        if (exo == null || exo.getCurrentMediaItem() == null) return;
        if (copy == null) {
            toast("The subtitle file could not be read");
            return;
        }
        if (exo.getCurrentMediaItem().mediaId.equals(key)) {
            useSubtitle(copy, name, mime);
            return;
        }
        // Another video plays by now. The one in the list must not keep the old file, which is deleted.
        for (int i = 0; i < exo.getMediaItemCount(); i++) {
            MediaItem m = exo.getMediaItemAt(i);
            if (!m.mediaId.equals(key)) continue;
            exo.replaceMediaItem(i, m.buildUpon().setSubtitleConfigurations(Collections.singletonList(subtitle(copy, name, mime))).build());
        }
    }

    void useSubtitle(Uri uri, String name, String mime) {
        MediaItem m = exo.getCurrentMediaItem();
        newSubtitle = name;
        exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).clearOverridesOfType(C.TRACK_TYPE_TEXT).build());
        replaceItem(m.buildUpon().setSubtitleConfigurations(Collections.singletonList(subtitle(uri, name, mime))).build());
        osd("Subtitle added");
    }

    private void removeSubtitle() {
        MediaItem m = exo.getCurrentMediaItem();
        if (m == null) return;
        newSubtitle = null;
        replaceItem(m.buildUpon().setSubtitleConfigurations(Collections.emptyList()).build());
        store.setSubtitle(m.mediaId, null, null, null);
        osd("Subtitle removed");
    }

    private void subtitlePlaceDialog() {
        TextView value = new TextView(this);
        Runnable show = () -> {
            value.setText(SubtitleLook.placeName(SubtitleLook.place(store.prefs)));
        };
        show.run();
        AlertDialog d = topDialog("Subtitle position", value, new String[] {"Lower", "Higher"},
                new Runnable[] {() -> moveSubtitle(-4, show), () -> moveSubtitle(4, show)}, "Reset");
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> { // stays open
            store.prefs.edit().remove("subPlace").apply();
            show.run();
        });
    }

    private void moveSubtitle(int by, Runnable show) {
        store.prefs.edit().putInt("subPlace", (int) Util.clamp(SubtitleLook.place(store.prefs) + by, 0, 80)).apply();
        show.run();
    }

    void setSubtitleDelay(long ms) {
        ms = Util.clamp(ms, -60_000, 60_000);
        delayedText.delayUs = ms * 1000;
        MediaItem m = exo.getCurrentMediaItem();
        if (m != null) store.setSubtitleDelay(m.mediaId, ms);
        later(reread, 350); // several quick presses: once
    }

    void setSoundDelay(long ms) {
        ms = Util.clamp(ms, -5_000, 5_000);
        delayedSound.delayUs = ms * 1000;
        MediaItem m = exo.getCurrentMediaItem();
        if (m != null) store.setSoundDelay(m.mediaId, ms);
        later(reread, 350);
    }

    private void subtitleDelayDialog() {
        delayDialog("Subtitle delay (+ later, - earlier)", new int[] {-1000, -100, 100, 1000}, () -> delayedText.delayUs / 1000, this::setSubtitleDelay);
    }

    private void soundDelayDialog() {
        delayDialog("Audio delay (+ later, - earlier)", new int[] {-500, -50, 50, 500}, () -> delayedSound.delayUs / 1000, this::setSoundDelay);
    }

    private void delayDialog(String heading, int[] steps, LongSupplier now, LongConsumer set) {
        TextView value = new TextView(this);
        value.setText(Util.delay(now.getAsLong()));
        String[] labels = new String[steps.length];
        Runnable[] acts = new Runnable[steps.length];
        for (int i = 0; i < steps.length; i++) {
            int step = steps[i];
            labels[i] = (step < 0 ? "-" : "+") + Util.speed(Math.abs(step) / 1000f).replace('x', 's');
            acts[i] = () -> {
                set.accept(now.getAsLong() + step);
                value.setText(Util.delay(now.getAsLong()));
            };
        }
        AlertDialog d = topDialog(heading, value, labels, acts, "Reset");
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> { // stays open
            set.accept(0);
            value.setText(Util.delay(0));
        });
    }

    /** At the top and without darkening, so the video can be watched. Half of the buttons left of the value, half right. */
    private AlertDialog topDialog(String heading, TextView value, String[] labels, Runnable[] acts, String neutral) {
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setPadding((int) (8 * dp), (int) (8 * dp), (int) (8 * dp), 0);
        value.setGravity(Gravity.CENTER);
        value.setTextColor(getColor(R.color.text));
        for (int i = 0; i < labels.length; i++) {
            Runnable act = acts[i];
            if (i == labels.length / 2) row.addView(value, new LinearLayout.LayoutParams((int) (110 * dp), LinearLayout.LayoutParams.WRAP_CONTENT));
            Button b = new Button(this, null, androidx.appcompat.R.attr.borderlessButtonStyle);
            b.setAllCaps(false);
            b.setText(labels[i]);
            b.setOnClickListener(v -> act.run());
            row.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        AlertDialog d = show(new AlertDialog.Builder(this).setTitle(heading).setView(row)
                .setPositiveButton("OK", null).setNeutralButton(neutral, null));
        d.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        d.getWindow().setGravity(Gravity.TOP);
        return d;
    }

    private void moreDialog() {
        MediaItem m = exo.getCurrentMediaItem();
        if (m == null) return;
        Panel p = panel("Options");
        Options o = p.rows;
        boolean many = exo.getMediaItemCount() > 1, picture = exo.getVideoSize().width > 0;
        o.section("Quick settings");
        o.toggle(R.drawable.op_timer, "Duration", "Times and seek bar", !store.hideTimes(), on -> toggleTimes());
        if (many) o.toggle(R.drawable.op_next, "Autoplay next video", null, autoNext(), on -> store.set("autoNext", on));
        if (!secret()) o.toggle(R.drawable.op_headphones, "Background audio", null, store.is("background", false), on -> store.set("background", on));

        o.section("This video");
        if (many) o.row(R.drawable.op_playlist, "Playlist", exo.getCurrentMediaItemIndex() + 1 + " / " + exo.getMediaItemCount(), this::playlistDialog);
        if (m.mediaId.startsWith("content://media/")) { // others are not in our library
            o.toggle(R.drawable.op_star, "Favorite", null, store.favourite(m.mediaId), on -> store.setFavourite(m.mediaId, on));
        }
        if (!exo.isCurrentMediaItemLive()) {
            o.row(R.drawable.op_clock, "Go to time", null, this::timeDialog);
            int marks = store.bookmarks(m.mediaId).size();
            o.row(R.drawable.op_bookmark, "Bookmarks", marks == 0 ? null : String.valueOf(marks), this::bookmarkDialog);
        }
        if (inQueue(m.mediaId) != null) o.row(R.drawable.op_fast, "Skip intro and credits", null, this::introDialog);
        o.row(R.drawable.op_info, "Video information", null, this::infoDialog);

        o.section("Playback");
        o.row(R.drawable.op_night, "Sleep timer", sleepAtEnd ? "End of video" : sleepAt > 0 ? Util.time(sleepAt - SystemClock.uptimeMillis()) + " left" : "Off", this::sleepDialog);
        o.row(R.drawable.op_repeat, "Repeat", SettingsActivity.REPEATS[exo.getRepeatMode()], () -> pick("Repeat", SettingsActivity.REPEATS, exo.getRepeatMode(), exo::setRepeatMode));
        if (many) o.toggle(R.drawable.op_shuffle, "Shuffle", null, exo.getShuffleModeEnabled(), exo::setShuffleModeEnabled);
        o.row(R.drawable.op_delay, "A-B repeat", loopB != C.TIME_UNSET ? "On - turn off" : loopA != C.TIME_UNSET ? "Set point B here" : "Set point A here", this::markLoop);
        o.row(R.drawable.op_touch, "Double-tap seek", skipMs() / 1000 + "s", this::skipDialog);
        o.row(R.drawable.op_equalizer, "Equalizer", store.is("eq", false) ? "On" : "Off", this::equalizerDialog);

        boolean q = Build.VERSION.SDK_INT >= 29 && !secret() && !guarded; // these end in the gallery
        if (picture || brightness >= 0) o.section("Picture");
        if (picture) {
            if (q) o.row(R.drawable.op_camera, "Take screenshot", null, () -> Screenshot.take(this, this.picture, exo.getVideoSize(), String.valueOf(title.getText()), this::osd));
            o.row(R.drawable.op_palette, "Color adjustment", null, this::colourDialog);
            o.row(R.drawable.op_turn, "Rotate and mirror", null, this::turnDialog);
            o.row(R.drawable.op_frames, "Frame by frame", null, this::frameDialog);
        }
        if (brightness >= 0) {
            o.row(R.drawable.op_light, "Use the phone's brightness", null, () -> {
                brightness = -1;
                store.prefs.edit().remove("brightness").apply();
                applyBrightness();
            });
        }

        if (q && Saver.busy()) {
            o.section("Save");
            o.row(R.drawable.op_close, "Stop saving", null, () -> {
                Saver.cancel();
                osd("Stopped");
            });
        } else if (q && !isWeb(Uri.parse(m.mediaId))) {
            o.section("Save");
            o.row(R.drawable.op_cut, "Save A-B clip", "Movies/Novex Player", null, () -> save(false));
            if (canSaveAudio()) o.row(R.drawable.op_music, "Save audio", "Music/Novex Player, m4a", null, () -> save(true));
        }

        o.section("More");
        o.row(R.drawable.op_settings, "All settings", null, this::openSettings);
        show(p);
    }

    /** To a place in the video, but not onto the end: that starts the next one. */
    private void jump(long ms) {
        if (!seekable()) return;
        exo.seekTo(place(Util.clamp(ms, 0, Math.max(0, duration() - 1000))));
        osd(Util.time(ms));
    }

    private void timeDialog() {
        if (!seekable()) return;
        EditText e = new EditText(this);
        e.setHint("12:30 or 1:23:45 (5 alone = 5 minutes)");
        e.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_ACTION_DONE);
        int p = (int) (20 * getResources().getDisplayMetrics().density);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(p, p / 2, p, 0);
        box.addView(e);
        AlertDialog dialog = show(new AlertDialog.Builder(this).setTitle("Go to time" + (store.hideTimes() ? "" : " (length " + Util.time(duration()) + ")")).setView(box)
                .setPositiveButton("Go", (d, w) -> {
                    long to = Util.parseTime(e.getText().toString());
                    if (to < 0) toast("Type the time like this: 12:30");
                    else if (to > duration()) toast(store.hideTimes() ? "The video is not that long" : "The video is only " + Util.time(duration()) + " long");
                    else jump(to);
                }).setNegativeButton("Cancel", null));
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        e.requestFocus();
    }

    private void bookmarkDialog() {
        if (!seekable()) return;
        String key = exo.getCurrentMediaItem().mediaId;
        long here = Math.min(position(), duration());
        TreeSet<Long> marks = store.bookmarks(key);
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        names.add("+ Add bookmark here (" + Util.time(here) + ")");
        acts.add(() -> {
            marks.add(here / 1000 * 1000); // twice in the same second is one
            store.setBookmarks(key, marks);
            osd("Bookmark added: " + Util.time(here));
        });
        for (long t : marks) {
            names.add(Util.time(t));
            acts.add(() -> jumpIn(key, t));
        }
        if (!marks.isEmpty()) {
            names.add("Delete bookmarks");
            acts.add(() -> deleteBookmarks(key, marks));
        }
        show(new AlertDialog.Builder(this).setTitle("Bookmarks").setItems(names.toArray(new String[0]), (d, i) -> acts.get(i).run()));
    }

    /** The next video may have started under the open dialog. */
    private void jumpIn(String key, long ms) {
        MediaItem m = exo.getCurrentMediaItem();
        if (m != null && m.mediaId.equals(key)) jump(ms);
    }

    private void deleteBookmarks(String key, TreeSet<Long> marks) {
        List<Long> all = new ArrayList<>(marks);
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) names[i] = Util.time(all.get(i));
        show(new AlertDialog.Builder(this).setTitle("Which ones to delete?")
                .setMultiChoiceItems(names, null, (d, i, on) -> {
                    if (on) marks.remove(all.get(i));
                    else marks.add(all.get(i));
                })
                .setPositiveButton("Delete", (d, w) -> store.setBookmarks(key, marks)).setNegativeButton("Cancel", null));
    }

    void frameDialog() {
        if (!seekable()) return;
        exo.pause();
        setControls(false); // they would cover the picture
        TextView value = new TextView(this);
        Runnable now = () -> { if (exo != null) value.setText(Util.exactTime(frameUs == C.TIME_UNSET ? position() : frameUs / 1000)); };
        now.run();
        AlertDialog d = topDialog("Frame by frame", value, new String[] {"« Previous", "Next »"}, new Runnable[] {() -> step(false), () -> step(true)}, "Screenshot");
        View shot = d.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (Build.VERSION.SDK_INT < 29 || secret() || guarded) shot.setVisibility(View.GONE);
        else shot.setOnClickListener(v -> Screenshot.take(this, picture, exo.getVideoSize(), String.valueOf(title.getText()), this::toast)); // stays open
        frameShown = now;
        d.setOnDismissListener(x -> { if (frameShown == now) frameShown = null; });
    }

    void colourDialog() {
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (20 * dp), (int) (4 * dp), (int) (12 * dp), 0);
        String[] names = {"Brightness", "Contrast", "Saturation"};
        int[] values = {picture.light, picture.contrast, picture.colour};
        List<SeekBar> bars = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            int which = i;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = new TextView(this);
            t.setText(names[i]);
            row.addView(t, new LinearLayout.LayoutParams((int) (72 * dp), LinearLayout.LayoutParams.WRAP_CONTENT));
            SeekBar s = new SeekBar(this);
            s.setContentDescription(names[i]);
            s.setMax(200);
            s.setProgress(values[i] + 100);
            s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar b, int p, boolean user) {
                    if (exo != null) setColour(which, Math.abs(p - 100) < 4 ? 0 : p - 100); // the middle is easy to find again
                }
                @Override public void onStartTrackingTouch(SeekBar b) {}
                @Override public void onStopTrackingTouch(SeekBar b) {}
            });
            row.addView(s, new LinearLayout.LayoutParams(0, (int) (36 * dp), 1));
            box.addView(row);
            bars.add(s);
        }
        setControls(false); // they would cover the picture
        AlertDialog d = show(new AlertDialog.Builder(this).setView(box).setPositiveButton("OK", null).setNeutralButton("Reset", null));
        d.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        d.getWindow().setGravity(Gravity.TOP);
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> { // stays open
            for (SeekBar s : bars) s.setProgress(100);
        });
    }

    void setColour(int which, int value) {
        if (which == 0) picture.light = value;
        else if (which == 1) picture.contrast = value;
        else picture.colour = value;
        store.prefs.edit().putInt(which == 0 ? "light" : which == 1 ? "contrast" : "colour", value).apply();
        if (picture.apply(false)) later(repaint, 50);
    }

    private void turnDialog() {
        setControls(false);
        TextView value = new TextView(this);
        Runnable now = () -> value.setText((picture.mirror ? (4 - picture.turn) % 4 : picture.turn) * 90 + "°" + (picture.mirror ? "\nmirrored" : ""));
        now.run();
        AlertDialog d = topDialog("Rotate video", value, new String[] {"« Left", "Right »"}, new Runnable[] {
                () -> { turnSeen(3); now.run(); }, () -> { turnSeen(1); now.run(); }},
                "Mirror");
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> { // stays open
            setTurn(picture.turn, !picture.mirror);
            now.run();
        });
    }

    /** Quarters to the right of what is on the screen: in a mirror the video itself turns the other way. */
    void turnSeen(int quarters) { setTurn((picture.turn + (picture.mirror ? 4 - quarters : quarters)) % 4, picture.mirror); }

    void setTurn(int turn, boolean mirror) {
        MediaItem m = exo == null ? null : exo.getCurrentMediaItem();
        if (m == null) return;
        picture.turn = turn;
        picture.mirror = mirror;
        store.setTurn(m.mediaId, turn());
        resetZoom();
        if (picture.apply(false)) later(repaint, 50);
        turned();
    }

    private void introDialog() {
        MediaItem m = exo.getCurrentMediaItem();
        Video v = m == null ? null : inQueue(m.mediaId);
        if (v == null || !seekable()) return;
        long here = position(), left = duration() - here, intro = store.intro(v.folderId), end = store.credits(v.folderId);
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        names.add("Intro ends here (" + Util.time(here) + ")");
        acts.add(() -> {
            if (here < 1000 || here * 2 > duration()) {
                toast("First go to the place where the intro ends");
                return;
            }
            store.setIntro(v.folderId, here);
            prep("Videos in this folder now start at " + Util.time(here), true);
        });
        names.add("Credits start here (last " + Util.time(left) + ")");
        acts.add(() -> {
            if (left < 1000 || left * 2 > duration()) {
                toast("First go to the place where the credits start");
                return;
            }
            store.setCredits(v.folderId, left);
            readCredits();
            prep("In this folder the last " + Util.time(left) + " are skipped", true);
        });
        if (intro > 0) {
            names.add("Stop skipping the intro (now " + Util.time(intro) + ")");
            acts.add(() -> store.setIntro(v.folderId, 0));
        }
        if (end > 0) {
            names.add("Stop skipping the credits (now last " + Util.time(end) + ")");
            acts.add(() -> {
                store.setCredits(v.folderId, 0);
                readCredits();
            });
        }
        show(new AlertDialog.Builder(this).setTitle("For the folder \"" + v.folder + "\"").setItems(names.toArray(new String[0]), (d, i) -> acts.get(i).run()));
    }

    /** The player shows the first picture at or after the place it is sent to. */
    void step(boolean forward) {
        if (exo.getPlaybackState() == Player.STATE_BUFFERING) return; // the last one is not there yet
        Format f = exo.getVideoFormat();
        float gap = f != null && f.frameRate > 0 ? 1000 / f.frameRate : 40;
        long at = frameUs == C.TIME_UNSET ? position() : frameUs / 1000;
        long to = forward ? frameUs == C.TIME_UNSET ? at + Math.round(gap) : at + 1 : at - Math.round(gap * 1.5f);
        exo.seekTo(Util.clamp(to, 0, Math.max(0, duration() - 1)));
    }

    /** The sound track that is playing, or null. */
    private TrackSelectionOverride playingSound() {
        for (Tracks.Group g : exo.getCurrentTracks().getGroups()) {
            if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int i = 0; i < g.length; i++) if (g.isTrackSelected(i)) return new TrackSelectionOverride(g.getMediaTrackGroup(), i);
        }
        return null;
    }

    private boolean canSaveAudio() {
        MediaItem m = exo == null ? null : exo.getCurrentMediaItem();
        return m != null && Build.VERSION.SDK_INT >= 29 && !secret() && !guarded && !isWeb(Uri.parse(m.mediaId)) && playingSound() != null;
    }

    /** Its place stays, so that the play button is in the middle. */
    private void showSaveAudio() { findViewById(R.id.saveAudioBtn).setVisibility(canSaveAudio() ? View.VISIBLE : View.INVISIBLE); }

    @RequiresApi(29)
    private void save(boolean soundOnly) {
        if (!seekable()) return;
        if (Sealer.busy() || Copier.busy()) {
            osd("Something else is being saved. Please wait");
            return;
        }
        if (!soundOnly && loopB == C.TIME_UNSET) {
            prep("First mark the clip with A-B repeat: point A at its start, point B at its end", true);
            return;
        }
        MediaItem m = exo.getCurrentMediaItem();
        TrackSelectionOverride track = playingSound();
        String name = Util.fileName(String.valueOf(title.getText()));
        if (!soundOnly) name += " " + (Util.time(loopA) + "-" + Util.time(loopB)).replace(':', '.');
        Saver.save(this, m.localConfiguration.uri, name, soundOnly ? 0 : loopA, soundOnly ? duration() : loopB, duration(), soundOnly,
                track, track == null ? null : track.mediaTrackGroup.getFormat(0).language);
        osd(soundOnly ? "Saving audio" : "Saving clip");
    }

    private void playlistDialog() {
        String[] names = new String[exo.getMediaItemCount()];
        for (int i = 0; i < names.length; i++) names[i] = (i + 1) + ". " + exo.getMediaItemAt(i).mediaMetadata.title;
        pick("Playlist", names, exo.getCurrentMediaItemIndex(), i -> {
            if (i == exo.getCurrentMediaItemIndex()) return;
            savePosition();
            exo.seekToDefaultPosition(i);
            exo.prepare();
            exo.play();
        });
    }

    private void skipDialog() {
        int[] secs = SettingsActivity.SKIPS;
        String[] names = new String[secs.length];
        int now = -1;
        for (int i = 0; i < secs.length; i++) {
            names[i] = secs[i] + " seconds";
            if (secs[i] * 1000L == skipMs()) now = i;
        }
        pick("Double-tap seek", names, now, i -> store.prefs.edit().putInt("skip", secs[i]).apply());
    }

    private void markLoop() {
        long pos = position();
        if (loopB != C.TIME_UNSET) {
            loopA = loopB = C.TIME_UNSET;
            osd("A-B repeat off");
        } else if (loopA == C.TIME_UNSET) {
            if (!seekable()) return;
            loopA = pos;
            osd("A = " + Util.time(pos));
        } else if (pos < loopA + 1000) {
            osd("B must come after A");
        } else {
            loopB = Math.min(pos, duration() - 500); // on the very end the next video would come first
            osd("B = " + Util.time(pos));
        }
    }

    private void sleepAtEnd(boolean on) {
        sleepAtEnd = on;
        pauseAtEnd();
    }

    private void sleepDialog() {
        int[] mins = {0, 10, 20, 30, 45, 60, 90, -1};
        String[] names = {"Off", "10 minutes", "20 minutes", "30 minutes", "45 minutes", "60 minutes", "90 minutes", "At the end of this video"};
        show(new AlertDialog.Builder(this).setTitle("Sleep timer").setItems(names, (d, i) -> {
            handler.removeCallbacks(sleepNow);
            sleepAt = 0;
            sleepAtEnd(mins[i] < 0);
            if (mins[i] > 0) {
                sleepAt = SystemClock.uptimeMillis() + mins[i] * 60_000L;
                handler.postAtTime(sleepNow, sleepAt);
            }
            osd("Sleep timer: " + names[i]);
        }));
    }

    private void infoDialog() {
        StringBuilder s = new StringBuilder("Length: " + Util.time(duration()));
        Format v = exo.getVideoFormat(), a = exo.getAudioFormat();
        if (v != null) {
            s.append("\nVideo: ").append(v.width).append(" x ").append(v.height).append("  ").append(v.sampleMimeType);
            if (v.frameRate > 0) s.append("  ").append(Math.round(v.frameRate)).append(" fps");
            s.append("\nDecoder: ").append(videoDecoder);
            DecoderCounters n = exo.getVideoDecoderCounters();
            if (n != null) {
                n.ensureUpdated();
                s.append("\nFrames: ").append(n.renderedOutputBufferCount).append(" shown, ").append(n.droppedBufferCount).append(" dropped");
            }
            s.append("\nScreen: ").append(Math.round(getWindowManager().getDefaultDisplay().getRefreshRate())).append(" Hz");
            if (picture.special()) s.append("\nColor or rotation effect: ON (uses more battery)");
        }
        if (a != null) s.append("\nAudio: ").append(a.sampleMimeType).append("  ").append(a.sampleRate).append(" Hz  ").append(a.channelCount).append(" ch");
        show(new AlertDialog.Builder(this).setTitle(title.getText()).setMessage(s).setPositiveButton("OK", null));
    }

    private void equalizerDialog() {
        boolean on = store.prefs.getBoolean("eq", false);
        if (!fx.setEqualizer(true)) { // also needed to read the bands
            fx.setEqualizer(false);
            toast("The equalizer needs a video with sound that is playing");
            return;
        }
        fx.setEqualizer(on);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, 0);
        SwitchCompat sw = new SwitchCompat(this);
        sw.setText("Equalizer");
        sw.setChecked(on);
        sw.setOnCheckedChangeListener((b, c) -> fx.setEqualizer(c));
        box.addView(sw);
        List<SeekBar> bars = new ArrayList<>();
        try {
            short[] range = fx.eq.getBandLevelRange();
            LinearLayout presets = new LinearLayout(this);
            for (short n = 0; n < fx.eq.getNumberOfPresets(); n++) {
                short preset = n;
                Button b = new Button(this, null, androidx.appcompat.R.attr.borderlessButtonStyle);
                b.setAllCaps(false);
                b.setText(fx.eq.getPresetName(n));
                b.setOnClickListener(x -> {
                    short[] levels = fx.preset(preset);
                    if (levels == null) return;
                    sw.setChecked(true);
                    for (int i = 0; i < bars.size(); i++) bars.get(i).setProgress(levels[i] - range[0]); // also saves them
                });
                presets.addView(b);
            }
            HorizontalScrollView side = new HorizontalScrollView(this);
            side.addView(presets);
            box.addView(side);
            for (short b = 0; b < fx.eq.getNumberOfBands(); b++) {
                short band = b;
                int hz = fx.eq.getCenterFreq(b) / 1000;
                TextView t = new TextView(this);
                t.setText(hz >= 1000 ? hz / 1000 + " kHz" : hz + " Hz");
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                box.addView(t);
                SeekBar s = new SeekBar(this);
                s.setMax(range[1] - range[0]);
                s.setProgress(fx.eq.getBandLevel(b) - range[0]);
                s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar x, int p, boolean user) {
                        if (user && !sw.isChecked()) sw.setChecked(true);
                        fx.setBand(band, (short) (p + range[0]));
                    }
                    @Override public void onStartTrackingTouch(SeekBar x) {}
                    @Override public void onStopTrackingTouch(SeekBar x) {}
                });
                bars.add(s);
                box.addView(s, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, pad * 2));
            }
        } catch (RuntimeException e) {
            toast("The equalizer does not work on this phone");
            return;
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog d = show(new AlertDialog.Builder(this).setView(scroll).setPositiveButton("OK", null)
                .setNeutralButton("Reset", null));
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(x -> { // stays open
            for (SeekBar s : bars) s.setProgress(s.getMax() / 2);
        });
    }

    // ---------------------------------------------------------------- small window

    /** The sound goes on when the player is not seen. */
    private boolean background() { return !secret() && store.is("background", false); }

    private boolean pipSupported() { return !secret() && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE); }

    private PictureInPictureParams pipParams() {
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder();
        if (ratio() > 0) {
            float r = Util.clamp(ratio(), 0.42f, 2.38f); // Android refuses others
            b.setAspectRatio(new Rational((int) (r * 1000), 1000));
        }
        // The Home button goes home. Only who wants it in the settings gets the small window there, unless there is sound in the background.
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(wantsToPlay() && store.pipOnHome() && !background());
        return b.build();
    }

    private void updatePipParams() {
        if (Build.VERSION.SDK_INT >= 31) later(sendPipParams, 300);
    }

    private void enterPip() {
        setControls(false); // now, so the buttons are not seen shrinking
        try {
            if (!enterPictureInPictureMode(pipParams())) toast("Picture-in-picture is turned off in the phone's settings");
        } catch (RuntimeException e) {
            toast("Picture-in-picture does not work on this phone");
        }
    }

    @Override protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (secret() && Vault.leaving()) {
            if (exo != null) exo.pause();
            finish();
            return;
        }
        if (Build.VERSION.SDK_INT < 31 && pipSupported() && wantsToPlay() && !isFinishing()
                && store.pipOnHome() && !background()) enterPip();
    }

    @Override public void onPictureInPictureModeChanged(boolean pip, @NonNull Configuration c) {
        super.onPictureInPictureModeChanged(pip, c);
        inPip = pip;
        guest = false;
        if (pip) {
            closeDialog();
            resetZoom();
            setControls(false);
            hideUnlock.run();
            hideOsd.run();
        } else if (!started) { // closed with its X, not made big again: silence, also when background sound is on
            resumeOnStart = false;
            if (exo != null) exo.pause();
        } else {
            fitOrientation();
            if (gestures.locked) return;
            setControls(true);
            hideSoon();
        }
    }

    // ---------------------------------------------------------------- lifecycle

    @Override protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        unpack(intent);
        if (intent.getData() == null || exo == null) return; // the media notification only brings us back
        if (!allowed(intent.getData())) return;
        setIntent(intent);
        guest = foreign(intent);
        savePosition();
        fixer.cancel();
        hidePrep.run();
        closeDialog(); // a menu of the video before
        open(intent);
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        if (exo == null) return;
        if (userRotated) turning.enable();
        if (secret() && !Vault.isOpen()) { // the app was left meanwhile: the PIN is needed again
            finish();
            return;
        }
        exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false).build());
        if (background()) PlaybackService.attach(this, session);
        if (resumeOnStart) exo.play();
        resumeOnStart = false;
    }

    /** Here and not only in onStop: the library shows itself, with the watched bars, before our onStop. */
    @Override protected void onPause() {
        super.onPause();
        savePosition();
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        guest = false;
        if (exo == null) return;
        turning.disable();
        stopScrub();
        savePosition();
        if (brightness >= 0 && store.is("keepBrightness", true)) store.prefs.edit().putFloat("brightness", brightness).apply();
        if (background() && wantsToPlay() && !isFinishing()) {
            // Sound only: do not spend battery on pictures nobody sees.
            exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build());
        } else {
            resumeOnStart = wantsToPlay();
            exo.pause();
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        closeDialog();
        if (Build.VERSION.SDK_INT >= 29 && Saver.listener == saveProgress) Saver.listener = null;
        if (exo == null) return;
        store.prefs.unregisterOnSharedPreferenceChangeListener(settings);
        fixer.cancel();
        fx.release();
        if (session != null) {
            PlaybackService.detach(session);
            session.release();
        }
        playerView.setPlayer(null);
        exo.release();
        exo = null;
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && exo != null) goImmersive();
    }
}
