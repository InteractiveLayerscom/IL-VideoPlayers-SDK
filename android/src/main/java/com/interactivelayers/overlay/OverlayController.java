package com.interactivelayers.overlay;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.hls.HlsManifest;
import androidx.media3.ui.PlayerView;
import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Presents IL graphics on the existing Media3 player. All public methods run on the main thread. */
@UnstableApi
public final class OverlayController implements AutoCloseable, Player.Listener, View.OnAttachStateChangeListener {
    /** Optional predicate for apps that expose stitched ad breaks on the program timeline. */
    public interface LinearAdDetector { boolean isLinearAd(long programTimeMs); }

    private final PlayerView view;
    private final Player player;
    private final String sidecar;
    private final String sessionId;
    private final String commerceLocale;
    private final String commerceCountry;
    private final Boolean television;
    private final OverlayNetwork network = new OverlayNetwork();
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable pulse = this::update;
    private final Timeline.Window window = new Timeline.Window();
    private final Rect visibleBounds = new Rect();
    private final Map<String, OverlayCue> cues = new LinkedHashMap<>();
    private final Set<String> measured = new HashSet<>();
    private final OverlayLayer layer;
    private final Set<String> viewed = new HashSet<>();
    private CommercePanel commercePanel;
    // A product the viewer opened, kept after its ad ended (web: commerce.mjs withinHold, session.mjs holding).
    private CommercePanel heldPanel;
    private String heldId;
    private View heldFocus;
    // The PlayerView controller set aside while an actionable ad is up (TV): what the host had, and whether the host
    // changed it since (then its value wins and the SDK no longer touches it).
    private boolean remoteHeld, hostController, hostChanged;
    // Where focus was before the ad took it: it goes back there when the ad and its panel are gone.
    private View focusBeforeAd;
    private SceneViews scene;
    private OverlayCue active;
    private Object lastManifest;
    private Future<?> polling;
    private Future<?> imageRequest;
    private long nextPoll;
    private long pollGeneration;
    private long imageGeneration;
    private boolean enabled = true;
    private boolean closed;
    private boolean linearAd;
    private String midrollCreativeId, midrollDeliveryId;
    // Buy during a break from the plan's break_url: the card comes from AdPlanDriver, not from the session feed.
    private boolean planBreak;
    private OverlayCue planBreakCue;
    private boolean secondaryVideo, secondaryVideoAudio;
    private LinearAdDetector adDetector;
    private final List<OverlayCue> planCues = new java.util.ArrayList<>();
    private PlanVisibility planVisibility;

    /** Told once per cue when a graphic from the ad plan is drawn on screen. */
    interface PlanVisibility { void cueVisible(String id); }

    /** Reads overlay DATERANGEs from the HLS media playlist already loaded by the player. */
    public static OverlayController attach(PlayerView view) {
        return new OverlayController(view, null, null, null, null, null);
    }

    /** Uses the session JSON endpoint as the source of graphics. A null ID generates a session UUID. */
    public static OverlayController attach(PlayerView view, String sidecarUrl, String sessionId) {
        return new OverlayController(view, sidecarUrl, sessionId, null, null, null);
    }

    /** Enables Shopify product offers on the session feed. Null television uses device detection. */
    public static OverlayController attachCommerce(PlayerView view, String sidecarUrl, String sessionId,
                                                   String locale, String country, Boolean television) {
        if (!OverlayCue.isHttps(sidecarUrl)) throw new IllegalArgumentException("Expected an HTTPS sidecar URL");
        return new OverlayController(view, sidecarUrl, sessionId, locale == null ? "en" : locale,
                country, television);
    }

    private OverlayController(PlayerView view, String sidecarUrl, String sessionId, String commerceLocale,
                              String commerceCountry, Boolean television) {
        checkMainThread();
        this.view = view;
        this.player = view.getPlayer();
        if (player == null || player.getApplicationLooper() != Looper.getMainLooper()) {
            throw new IllegalArgumentException("Set a main-thread Media3 Player on the PlayerView before attaching");
        }
        if (sidecarUrl != null && !OverlayCue.isHttps(sidecarUrl)) {
            throw new IllegalArgumentException("Expected an absolute HTTPS sidecar URL");
        }
        if (view.getTag(R.id.il_overlay_controller) != null) {
            throw new IllegalStateException("Close the previous overlay controller before attaching again");
        }
        this.sidecar = sidecarUrl;
        this.commerceLocale = commerceLocale;
        this.commerceCountry = commerceCountry != null && commerceCountry.matches("[A-Z]{2}") ?
                commerceCountry : null;
        this.television = television;
        this.sessionId = sessionId == null ? UUID.randomUUID().toString() : sessionId;
        layer = new OverlayLayer(view, this::measure);
        // Builds the product panels' Montserrat weights off the main thread before a panel opens (~12 ms on the emulator).
        if (commerceLocale != null) {
            android.content.Context context = view.getContext();
            workers.execute(() -> OverlayFonts.warm(context));
        }
        view.setTag(R.id.il_overlay_controller, this);
        view.addOnAttachStateChangeListener(this);
        player.addListener(this);
        update();
    }

    /** Suspends graphics and restores the original layout. Media playback remains owned by the app. */
    public void stop() {
        checkMainThread();
        enabled = false;
        releaseHeld();
        update();
    }

    public void start() {
        checkMainThread();
        if (!closed) {
            enabled = true;
            update();
        }
    }

    /** Call from the start/end callbacks of your stitched linear ad integration. */
    public void setLinearAdActive(boolean active) {
        setLinearAdActive(active, null, null);
    }

    /** Associates a playing VAST creative and its impression delivery with an opted-in shop. */
    public void setLinearAdActive(boolean active, String creativeId, String deliveryId) {
        checkMainThread();
        boolean shop = active && commerceLocale != null && OverlayCue.validIdentity(creativeId) && OverlayCue.validIdentity(deliveryId);
        linear(active, shop ? creativeId : null, shop ? deliveryId : null, null, false);
    }

    /**
     * The ad plan's Buy during a break: the playing ad's identity, then the card AdPlanDriver read from
     * {@code commerce.break_url} (null until it arrives). It is drawn exactly like the session feed's midroll card.
     */
    void setPlanBreakCard(String creativeId, String deliveryId, OverlayCue card) {
        checkMainThread();
        if (!OverlayCue.validIdentity(creativeId) || !OverlayCue.validIdentity(deliveryId)) {
            linear(true, null, null, null, false);
            return;
        }
        linear(true, creativeId, deliveryId, card, true);
    }

    private void linear(boolean active, String creative, String delivery, OverlayCue breakCard, boolean fromPlan) {
        planBreak = fromPlan;
        if (linearAd != active || !java.util.Objects.equals(creative, midrollCreativeId)
                || !java.util.Objects.equals(delivery, midrollDeliveryId)) {
            cancelPoll();
            if (sidecar != null) cues.clear();
            // A new break closes a product held from an earlier ad; the end of a break keeps it (web).
            clearActive();
            if (active) releaseHeld();
        }
        linearAd = active;
        midrollCreativeId = creative;
        midrollDeliveryId = delivery;
        planBreakCue = breakCard;
        update();
    }

    /** With a listener, cues run on content time, the timeline of IL's ad plan. Null restores program time. */
    void useContentClock(PlanVisibility visibility) {
        checkMainThread();
        planVisibility = visibility;
        update();
    }

    PlayerView playerView() { return view; }

    void setPlanCues(List<OverlayCue> items) {
        checkMainThread();
        planCues.clear();
        planCues.addAll(items);
        update();
    }

    private List<OverlayCue> scheduled() {
        List<OverlayCue> all = new java.util.ArrayList<>(cues.values());
        if (linearAd && planBreakCue != null) all.add(planBreakCue);
        if (!linearAd) all.addAll(planCues);
        return all;
    }

    /** Enables scene videos on devices with a second available decoder. */
    public void setSceneSecondaryVideoEnabled(boolean enabled) {
        checkMainThread();
        if (closed || secondaryVideo == enabled) return;
        secondaryVideo = enabled;
        renewSceneCapabilities();
    }

    /** Enables sound for authorized scene videos. The host must also enable secondary video. */
    public void setSceneSecondaryVideoAudioEnabled(boolean enabled) {
        checkMainThread();
        if (closed || secondaryVideoAudio == enabled) return;
        secondaryVideoAudio = enabled;
        renewSceneCapabilities();
    }

    private void renewSceneCapabilities() {
        if (sidecar != null) {
            cancelPoll();
            cues.clear();
        }
        if (scene != null) clearActive();
        update();
    }

    public void setLinearAdDetector(LinearAdDetector detector) {
        checkMainThread();
        adDetector = detector;
        update();
    }

    /** Gives the product panel first refusal of Back while retaining the host's fallback. */
    public boolean closeCommercePanel() {
        checkMainThread();
        if (heldPanel != null && heldPanel.closeDetails()) return true;
        return commercePanel != null && commercePanel.closeDetails();
    }

    @Override public void close() {
        checkMainThread();
        if (closed) return;
        stop();
        closed = true;
        holdRemote();
        player.removeListener(this);
        view.removeOnAttachStateChangeListener(this);
        view.setTag(R.id.il_overlay_controller, null);
        layer.remove();
        cues.clear();
        measured.clear();
        viewed.clear();
        lastManifest = null;
        adDetector = null;
        planCues.clear();
        planBreakCue = null;
        planVisibility = null;
        workers.shutdownNow();
    }

    @Override public void onViewAttachedToWindow(View v) { update(); }
    @Override public void onViewDetachedFromWindow(View v) {
        main.removeCallbacks(pulse);
        suspendRendering();
        releaseHeld();
        holdRemote();
    }

    @Override public void onEvents(Player player, Player.Events events) {
        if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
            cues.clear();
            lastManifest = null;
            clearActive();
            releaseHeld();
            cancelPoll();
        } else if (sidecar != null && events.contains(Player.EVENT_POSITION_DISCONTINUITY)) {
            cues.clear();
            clearActive();
            cancelPoll();
        }
        update();
    }

    private static void checkMainThread() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            throw new IllegalStateException("Use OverlayController on the main thread");
        }
    }

    private long programTime() {
        if (!enabled || closed || view.getPlayer() != player || !view.isAttachedToWindow() || !view.hasWindowFocus()
                || !view.isShown() || view.getWindowVisibility() != View.VISIBLE
                || view.getAlpha() <= 0f || !view.getGlobalVisibleRect(visibleBounds)
                || ((linearAd || player.isPlayingAd()) && midrollCreativeId == null)
                || (!player.isPlaying() && (player.getPlayWhenReady() || player.getPlaybackState() != Player.STATE_READY))) return C.TIME_UNSET;
        Timeline timeline = player.getCurrentTimeline();
        if (timeline.isEmpty()) return C.TIME_UNSET;
        timeline.getWindow(player.getCurrentMediaItemIndex(), window);
        long position = player.getContentPosition();
        if (planVisibility != null) {
            if (midrollCreativeId != null) return System.currentTimeMillis();
            return position < 0 ? C.TIME_UNSET : position;
        }
        long time = liveTime(window.windowStartTimeMs, position);
        if (time == C.TIME_UNSET) return midrollCreativeId == null ? C.TIME_UNSET : System.currentTimeMillis();
        return midrollCreativeId == null && adDetector != null && adDetector.isLinearAd(time) ? C.TIME_UNSET : time;
    }

    /**
     * The programme time of a position in a live window, or TIME_UNSET when it cannot be told. The position is
     * negative for a player that fell behind the start of the window and is still playing what it had loaded.
     */
    static long liveTime(long windowStartTimeMs, long positionMs) {
        if (windowStartTimeMs == C.TIME_UNSET || positionMs == C.TIME_UNSET) return C.TIME_UNSET;
        return windowStartTimeMs + positionMs;
    }

    private void update() {
        main.removeCallbacks(pulse);
        if (closed) return;
        try {
            render();
        } finally {
            // Whatever happened while rendering, the controller follows what is on screen.
            holdRemote();
        }
        if (enabled && view.isAttachedToWindow()) main.postDelayed(pulse, scene != null ? 32 : 200);
    }

    private void render() {
        // A video ad starting (a new break) closes a held product, unless the product belongs to that playing ad.
        if (heldPanel != null && (linearAd || player.isPlayingAd()) && !heldId.equals(midrollDeliveryId)) releaseHeld();
        long time = programTime();
        if (time == C.TIME_UNSET) {
            suspendRendering();
        } else {
            if (sidecar == null) readManifest();
            else if ((planVisibility == null || midrollCreativeId != null) && !planBreak && player.isPlaying() && polling == null
                    && SystemClock.elapsedRealtime() >= nextPoll) poll(time);
            OverlayCue cue = OverlayCue.at(scheduled(), time);
            if (!player.isPlaying() && (cue == null || (cue.scene == null && cue.linearCreativeId == null))) {
                suspendRendering();
            } else {
                present(cue, time);
            }
            measure();
        }
    }

    /**
     * Media3's PlayerView sees every key before its children: with its controller in use, a D-pad key only shows the
     * controller, which then takes focus. While an ad the viewer can act on is on screen on TV, the controller is
     * set aside so the remote reaches the ad (as web's scene keeps the keys); the host's setting comes back after.
     */
    private void holdRemote() {
        boolean actionable = !closed && enabled && view.isAttachedToWindow() && isTelevision()
                && (heldPanel != null || commercePanel != null || (scene != null && scene.hasActions()));
        if (remoteHeld && !hostChanged && view.getUseController()) hostChanged = true;  // the host's latest value wins
        if (actionable && !remoteHeld) {
            // Taken at once, also from a visible controller: every key would keep the controller up and the viewer
            // would never reach the ad. The controller goes away while the ad is up and comes back after.
            View before = view.getRootView().findFocus();
            focusBeforeAd = before != null && !isOverlayChild(before) ? before : null;
            hostController = view.getUseController();
            hostChanged = false;
            remoteHeld = true;
            if (hostController) view.setUseController(false);
        } else if (!actionable && remoteHeld) {
            remoteHeld = false;
            if (hostController && !hostChanged) view.setUseController(true);
            View restore = focusBeforeAd;
            focusBeforeAd = null;
            // Only when focus is on nothing or still on the SDK's own views: focus the host moved stays where it is.
            View now = view.getRootView().findFocus();
            boolean ownerless = now == null || !now.isShown() || isOverlayChild(now);
            if (ownerless && restore != null && restore.isAttachedToWindow() && restore.isShown()) restore.requestFocus();
        }
        if (scene != null) scene.allowFocus(adMayTakeFocus());
    }

    /** The ad takes focus only once the remote is its own, and never from an open product. */
    private boolean adMayTakeFocus() {
        return remoteHeld && heldPanel == null && (commercePanel == null || !commercePanel.expanded());
    }

    /**
     * The media keys PlayerControlView handles, with its semantics, while the SDK has set the host's controller aside
     * (PlayerView passes them to its controller only when the controller is in use).
     */
    boolean mediaKey(android.view.KeyEvent event) {
        if (!remoteHeld || !hostController || hostChanged || view.getUseController()) return false;
        int key = event.getKeyCode();
        boolean handled = key == android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || key == android.view.KeyEvent.KEYCODE_HEADSETHOOK
                || key == android.view.KeyEvent.KEYCODE_MEDIA_PLAY || key == android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
                || key == android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || key == android.view.KeyEvent.KEYCODE_MEDIA_REWIND
                || key == android.view.KeyEvent.KEYCODE_MEDIA_NEXT || key == android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        if (!handled) return false;
        if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) return true;
        if (key == android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            if (player.getPlaybackState() != Player.STATE_ENDED && player.isCommandAvailable(Player.COMMAND_SEEK_FORWARD)) player.seekForward();
        } else if (key == android.view.KeyEvent.KEYCODE_MEDIA_REWIND) {
            if (player.isCommandAvailable(Player.COMMAND_SEEK_BACK)) player.seekBack();
        } else if (event.getRepeatCount() == 0) {
            switch (key) {
                case android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case android.view.KeyEvent.KEYCODE_HEADSETHOOK:
                    androidx.media3.common.util.Util.handlePlayPauseButtonAction(player); break;
                case android.view.KeyEvent.KEYCODE_MEDIA_PLAY: androidx.media3.common.util.Util.handlePlayButtonAction(player); break;
                case android.view.KeyEvent.KEYCODE_MEDIA_PAUSE: androidx.media3.common.util.Util.handlePauseButtonAction(player); break;
                case android.view.KeyEvent.KEYCODE_MEDIA_NEXT:
                    if (player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)) player.seekToNext(); break;
                case android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                    if (player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS)) player.seekToPrevious(); break;
                default: break;
            }
        }
        return true;
    }

    private static boolean isOverlayChild(View focused) {
        for (View v = focused; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null)
            if (v instanceof CommercePanel || v instanceof SceneViews) return true;
        return false;
    }

    private void readManifest() {
        Object manifest = player.getCurrentManifest();
        if (manifest == lastManifest) return;
        lastManifest = manifest;
        if (!(manifest instanceof HlsManifest)) {
            cues.clear();
            return;
        }
        for (OverlayCue cue : OverlayCue.fromTags(((HlsManifest) manifest).mediaPlaylist.tags)) {
            cues.put(cue.id, cue);
        }
        // Keep playable DVR cues across playlist refreshes, including updates that omit a tag.
        Iterator<OverlayCue> history = cues.values().iterator();
        while (history.hasNext()) {
            if (history.next().end <= window.windowStartTimeMs) history.remove();
        }
    }

    private void poll(long timeMs) {
        long request = ++pollGeneration;
        boolean video = secondaryVideo, audio = secondaryVideoAudio;
        String creative = midrollCreativeId, delivery = midrollDeliveryId;
        polling = workers.submit(() -> {
            List<OverlayCue> result;
            try {
                result = network.windows(sidecar, sessionId, timeMs, commerceLocale, commerceCountry, video, audio, creative, delivery);
            } catch (IOException e) {
                result = Collections.emptyList();
            }
            List<OverlayCue> response = result;
            main.post(() -> {
                if (request != pollGeneration || closed) return;
                polling = null;
                nextPoll = SystemClock.elapsedRealtime() + 750;
                cues.clear();
                for (OverlayCue cue : response) {
                    if (creative != null && !(creative.equals(cue.linearCreativeId) && delivery.equals(cue.id))) continue;
                    if (creative == null && cue.linearCreativeId != null) continue;
                    if (commerceLocale != null || cue.commerce == null || cue.scene != null) cues.put(cue.id, cue);
                }
                update();
            });
        });
    }

    private void cancelPoll() {
        pollGeneration++;
        if (polling != null) polling.cancel(true);
        polling = null;
        nextPoll = 0;
    }

    private void suspendRendering() {
        if (sidecar != null) {
            if (polling != null || nextPoll != 0) cancelPoll();
            cues.clear();
        }
        clearActive();
    }

    private void present(OverlayCue cue, long time) {
        if (active != null && cue != null && active.id.equals(cue.id)
                && java.util.Objects.equals(active.imageUrl, cue.imageUrl) && active.format.equals(cue.format)
                && (active.scene == null) == (cue.scene == null)
                && java.util.Objects.equals(active.mimeType, cue.mimeType)) {
            if (active != cue && scene != null && secondaryVideoAudio) scene.applyAudioPermissions(cue.scene);
            active = cue;
            updateScene(time);
            return;
        }
        clearActive();
        if (cue == null) return;
        // The same ad back (after buffering or a pause) takes its open product back; a new card replaces a held one
        // (web: one card at a time).
        CommercePanel resumed = heldPanel != null && cue.id.equals(heldId) ? heldPanel : null;
        if (resumed != null) {
            heldPanel = null;
            resumed.onViewerClosed = null;
        }
        active = cue;
        if (resumed != null && cue.scene != null) {
            scene = new SceneViews(layer.container(), cue, network, workers, isTelevision(), secondaryVideo,
                    secondaryVideoAudio, this::measure,
                    commerceLocale != null ? (offer, focus) -> openOffer(cue, offer, focus) : null);
            scene.mediaKeys = this::mediaKey;
            updateScene(time);
            commercePanel = resumed;
            resumed.bringToFront();
            return;
        }
        commercePanel = resumed;
        if (cue.linearCreativeId != null) {
            if (commercePanel == null) {
                commercePanel = new CommercePanel(layer.container(), cue, null, network, workers, television,
                        () -> { releaseHeld(); markOpened(cue); });
                commercePanel.mediaKeys = this::mediaKey;
                keepHeldFocus();
            }
            return;
        }
        if (cue.scene != null) {
            scene = new SceneViews(layer.container(), cue, network, workers, isTelevision(), secondaryVideo,
                    secondaryVideoAudio, this::measure,
                    commerceLocale != null ? (offer, focus) -> openOffer(cue, offer, focus) : null);
            scene.mediaKeys = this::mediaKey;
            updateScene(time);
            keepHeldFocus();
            return;
        }
        long request = ++imageGeneration;
        imageRequest = workers.submit(() -> {
            Bitmap image = null;
            try {
                image = network.image(cue);
            } catch (IOException ignored) {
                // An unavailable image is never presented or measured.
            }
            Bitmap loaded = image;
            main.post(() -> {
                if (request != imageGeneration || closed) return;
                imageRequest = null;
                if (loaded != null && currentCueIsActive()) {
                    layer.show(active, loaded);
                    keepHeldFocus();
                    if (active.commerce != null && commercePanel == null) {
                        OverlayCue offer = active;
                        commercePanel = new CommercePanel(layer.container(), offer, loaded, network,
                                workers, television, () -> { releaseHeld(); markOpened(offer); });
                        commercePanel.mediaKeys = this::mediaKey;
                        keepHeldFocus();
                    } else if (commercePanel != null) commercePanel.bringToFront();
                }
            });
        });
    }

    private void clearActive() {
        if (active == null) return;
        imageGeneration++;
        if (imageRequest != null) imageRequest.cancel(true);
        imageRequest = null;
        OverlayCue ended = active;
        active = null;
        // The product the viewer has open outlives its ad: only the graphic goes (the súper lasts its window).
        if (commercePanel != null && commercePanel.expanded() && heldPanel == null && !closed && enabled) hold(commercePanel, ended);
        else if (commercePanel != null) commercePanel.dispose();
        commercePanel = null;
        if (scene != null) scene.dispose();
        scene = null;
        layer.clear();
    }

    /** A card appearing behind a held panel must not take the viewer's place in it. */
    private void keepHeldFocus() {
        if (heldPanel == null) return;
        heldPanel.bringToFront();
        if (!heldPanel.hasFocus() && heldFocus != null && heldFocus.isAttachedToWindow()) heldFocus.requestFocus();
    }

    private void hold(CommercePanel panel, OverlayCue cue) {
        heldFocus = panel.findFocus();
        heldPanel = panel;
        heldId = cue.id;
        panel.onViewerClosed = this::releaseHeld;
    }

    private void releaseHeld() {
        if (heldPanel == null) return;
        CommercePanel panel = heldPanel;
        heldPanel = null;
        boolean hadFocus = panel.hasFocus();
        panel.dispose();
        if (hadFocus) refocusAfterPanel();
    }

    /** After a panel closes: the ad's first tile, or with no ad on screen the focus from before the ad. */
    private void refocusAfterPanel() {
        if (scene != null && scene.focusFirst()) return;
        if (focusBeforeAd != null && focusBeforeAd.isAttachedToWindow() && focusBeforeAd.isShown()) focusBeforeAd.requestFocus();
    }

    private boolean currentCueIsActive() {
        if (active == null) return false;
        long time = programTime();
        OverlayCue selected = time == C.TIME_UNSET ? null : OverlayCue.at(scheduled(), time);
        return selected != null && active.id.equals(selected.id);
    }

    private boolean isTelevision() {
        return television != null ? television :
                (view.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_TYPE_MASK)
                    == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
                || view.getContext().getPackageManager().hasSystemFeature("android.software.leanback")
                || view.getContext().getPackageManager().hasSystemFeature("android.hardware.type.television");
    }

    private void updateScene(long time) {
        if (scene == null) return;
        scene.allowFocus(adMayTakeFocus());
        scene.update(time - active.start, player.isPlaying());
        layer.squeezeForScene(scene.ready() && "l".equals(active.format) && !"overlay".equals(active.layout));
    }

    private void openOffer(OverlayCue cue, OverlayScene.Offer offer, View focus) {
        if (!currentCueIsActive()) return;
        if (commercePanel != null) commercePanel.dispose();
        releaseHeld();
        CommercePanel[] opened = new CommercePanel[1];
        opened[0] = new CommercePanel(layer.container(), offer.commerce, null, offer.imageUrl, cue.brand,
                network, workers, television, () -> markOpened(cue.id, offer.id, offer.commerce.viewUrl), () -> {
                    // Closed by the viewer, open with its ad or held after it.
                    CommercePanel panel = opened[0];
                    if (heldPanel == panel) heldPanel = null;
                    if (commercePanel == panel) commercePanel = null;
                    panel.dispose();
                    // Back on the tile it came from, else the ad's first tile, else the focus from before the ad.
                    if (focus.isShown()) focus.requestFocus();
                    else refocusAfterPanel();
                });
        commercePanel = opened[0];
        commercePanel.mediaKeys = this::mediaKey;
        if (scene != null) scene.allowFocus(false);
    }

    private void markOpened(OverlayCue cue) { markOpened(cue.id, "", cue.commerce.viewUrl); }

    private void markOpened(String cueId, String productId, String url) {
        if (url == null || !viewed.add(cueId + "\u0000" + productId)) return;
        workers.execute(() -> {
            try { network.impression(url); } catch (IOException ignored) {}
        });
    }

    private void measure() {
        if (active == null || (active.impressionUrl == null && planVisibility == null) || measured.contains(active.id)
                || !(scene != null ? scene.isDrawnAndVisible() : layer.isDrawnAndVisible()) || !currentCueIsActive()) return;
        String url = active.impressionUrl;
        measured.add(active.id);
        if (planVisibility != null) planVisibility.cueVisible(active.id);
        if (url == null) return;
        workers.execute(() -> {
            try { network.impression(url); } catch (IOException ignored) {}
        });
    }
}
