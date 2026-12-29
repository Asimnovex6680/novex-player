package com.asim.videoplayer;

/** The player for the private folder. A screen of its own, so no other app can open it, and it has no small window. */
public class PrivatePlayerActivity extends PlayerActivity {
    @Override boolean secret() { return true; }
}
