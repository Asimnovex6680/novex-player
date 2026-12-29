package com.asim.videoplayer;

import android.content.SharedPreferences;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;

/** Volume above 100% and the equalizer. Some phones have neither, so every call may quietly do nothing. */
final class AudioFx {
    private final SharedPreferences prefs;
    private int sessionId;
    private LoudnessEnhancer boost;
    private float boostAmount;
    Equalizer eq;

    AudioFx(SharedPreferences prefs) { this.prefs = prefs; }

    void attach(int id) {
        if (id == 0 || id == sessionId) return;
        release();
        sessionId = id;
        setBoost(boostAmount);
        if (prefs.getBoolean("eq", false)) setEqualizer(true);
    }

    /** 0 = normal, 1 = twice as loud. */
    void setBoost(float v) {
        boostAmount = v;
        try {
            if (boost == null) {
                if (v <= 0 || sessionId == 0) return; // no effect in the audio path until it is needed
                boost = new LoudnessEnhancer(sessionId);
            }
            boost.setTargetGain((int) (v * 1500)); // millibel
            boost.setEnabled(v > 0);
        } catch (RuntimeException e) {
            if (boost != null) boost.release();
            boost = null;
        }
    }

    boolean setEqualizer(boolean on) {
        prefs.edit().putBoolean("eq", on).apply();
        try {
            if (eq == null) {
                if (!on) return true;
                if (sessionId == 0) return false;
                eq = new Equalizer(0, sessionId);
                for (short b = 0; b < eq.getNumberOfBands(); b++) {
                    if (prefs.contains("eq" + b)) setBand(b, (short) prefs.getInt("eq" + b, 0)); // one bad band must not stop the rest
                }
            }
            eq.setEnabled(on);
            return true;
        } catch (RuntimeException e) {
            if (eq != null) eq.release();
            eq = null;
            return false;
        }
    }

    void setBand(short band, short level) {
        prefs.edit().putInt("eq" + band, level).apply();
        try {
            if (eq != null) eq.setBandLevel(band, level);
        } catch (RuntimeException ignored) {
            // another app took the effect over
        }
    }

    /** Sets one of the phone's own presets. Returns its bands, or null when the phone refuses. */
    short[] preset(short n) {
        try {
            eq.usePreset(n);
            short[] levels = new short[eq.getNumberOfBands()];
            for (short b = 0; b < levels.length; b++) levels[b] = eq.getBandLevel(b);
            return levels;
        } catch (RuntimeException e) { // also when the sound was restarted under the open dialog
            return null;
        }
    }

    /** The settings were put back. */
    void reset() {
        int id = sessionId;
        release();
        attach(id);
    }

    void release() {
        if (boost != null) boost.release();
        if (eq != null) eq.release();
        boost = null;
        eq = null;
        sessionId = 0;
    }
}
