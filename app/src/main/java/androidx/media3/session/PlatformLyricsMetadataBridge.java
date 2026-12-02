/*
 * Bridges Media3 session presentation metadata (including extras["lyricInfo"] updates
 * skipped by MediaMetadata.equals()) directly to the active MediaSessionCompat / platform
 * MediaSession. Preserves current-track artwork bitmaps when matching mediaId.
 *
 * Pattern informed by Halcyon's LegacyArtworkCompat (Apache-2.0); attribution recorded in
 * THIRD_PARTY_NOTICES.md.
 */
package androidx.media3.session;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.util.BitmapLoader;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.legacy.MediaMetadataCompat;
import androidx.media3.session.legacy.MediaSessionCompat;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;

@UnstableApi
public final class PlatformLyricsMetadataBridge {
    private static final String KEY_LYRIC_INFO = "lyricInfo";
    private static final AtomicLong ARTWORK_SYNC_SEQUENCE = new AtomicLong(0L);

    private PlatformLyricsMetadataBridge() {}

    public static boolean syncCurrentMetadata(@Nullable MediaSession session, boolean force) {
        return syncCurrentMetadata(session, null, null, force);
    }

    public static boolean syncCurrentMetadata(
            @Nullable MediaSession session,
            @Nullable MediaItem currentItemOverride,
            @Nullable MediaMetadata metadataOverride,
            boolean force
    ) {
        return syncCurrentMetadataInternal(session, currentItemOverride, metadataOverride, null, force);
    }

    private static boolean syncCurrentMetadataInternal(
            @Nullable MediaSession session,
            @Nullable MediaItem currentItemOverride,
            @Nullable MediaMetadata metadataOverride,
            @Nullable Bitmap bitmapOverride,
            boolean force
    ) {
        try {
            if (session == null) return false;
            MediaSessionImpl impl = session.getImpl();
            if (impl == null || impl.isReleased()) return false;
            Player player = session.getPlayer();
            if (player == null || Looper.myLooper() != player.getApplicationLooper()) return false;
            MediaItem item = currentItemOverride != null ? currentItemOverride : player.getCurrentMediaItem();
            if (item == null) return false;

            MediaMetadata metadata = metadataOverride != null ? metadataOverride : player.getMediaMetadata();
            MediaSessionLegacyStub legacyStub = impl.getMediaSessionLegacyStub();
            if (legacyStub == null) return false;
            MediaSessionCompat sessionCompat = legacyStub.getSessionCompat();
            if (sessionCompat == null) return false;

            MediaMetadataCompat existing = sessionCompat.getController().getMetadata();
            if (!force && matchesPlatformMetadata(existing, item.mediaId, metadata)) {
                return false;
            }

            Bitmap preservedBitmap = bitmapOverride;
            if (preservedBitmap == null && existing != null &&
                    Objects.equals(item.mediaId, existing.getString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID))) {
                preservedBitmap = extractBitmap(existing.getBundle());
            }
            if (preservedBitmap == null) {
                preservedBitmap = tryLoadOrScheduleBitmap(session, impl, player, item.mediaId, metadata);
            }

            long rawDuration = player.isCurrentMediaItemLive() ? C.TIME_UNSET : player.getDuration();
            long durationMs = (rawDuration == C.TIME_UNSET && metadata.durationMs != null)
                    ? metadata.durationMs
                    : rawDuration;

            MediaMetadataCompat compat = LegacyConversions.convertToMediaMetadataCompat(
                    metadata,
                    item.mediaId,
                    item.requestMetadata.mediaUri,
                    durationMs,
                    preservedBitmap
            );
            sessionCompat.setMetadata(compat);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    @Nullable
    public static Bundle readPlatformMetadataBundle(@Nullable MediaSession session) {
        try {
            if (session == null) return null;
            MediaSessionImpl impl = session.getImpl();
            if (impl == null || impl.isReleased()) return null;
            MediaSessionLegacyStub legacyStub = impl.getMediaSessionLegacyStub();
            if (legacyStub == null) return null;
            MediaSessionCompat sessionCompat = legacyStub.getSessionCompat();
            if (sessionCompat == null) return null;
            MediaMetadataCompat compat = sessionCompat.getController().getMetadata();
            return compat == null ? null : compat.getBundle();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean matchesPlatformMetadata(
            @Nullable MediaMetadataCompat existing,
            String mediaId,
            MediaMetadata metadata
    ) {
        if (existing == null) return false;
        if (!Objects.equals(mediaId, existing.getString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID))) {
            return false;
        }
        if (!TextUtils.equals(metadata.title, existing.getText(MediaMetadataCompat.METADATA_KEY_TITLE))) {
            return false;
        }
        if (!TextUtils.equals(metadata.artist, existing.getText(MediaMetadataCompat.METADATA_KEY_ARTIST))) {
            return false;
        }
        if (!TextUtils.equals(
                metadata.description,
                existing.getText(MediaMetadataCompat.METADATA_KEY_DISPLAY_DESCRIPTION)
        )) {
            return false;
        }
        String desiredLyricInfo = metadata.extras == null ? null : metadata.extras.getString(KEY_LYRIC_INFO);
        String currentLyricInfo = existing.getString(KEY_LYRIC_INFO);
        return Objects.equals(desiredLyricInfo, currentLyricInfo);
    }

    @Nullable
    private static Bitmap extractBitmap(@Nullable Bundle bundle) {
        if (bundle == null) return null;
        String[] keys = new String[] {
                MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON,
                MediaMetadataCompat.METADATA_KEY_ALBUM_ART,
                MediaMetadataCompat.METADATA_KEY_ART
        };
        for (String key : keys) {
            try {
                @SuppressWarnings("deprecation")
                Object value = bundle.getParcelable(key);
                if (value instanceof Bitmap) {
                    return (Bitmap) value;
                }
            } catch (RuntimeException ignored) {
                // Ignore malformed parcelable extras from platform cache.
            }
        }
        return null;
    }

    @Nullable
    private static Bitmap tryLoadOrScheduleBitmap(
            MediaSession session,
            MediaSessionImpl impl,
            Player player,
            String capturedMediaId,
            MediaMetadata metadata
    ) {
        BitmapLoader loader = impl.getBitmapLoader();
        if (loader == null) return null;
        ListenableFuture<Bitmap> future = loader.loadBitmapFromMetadata(metadata);
        if (future == null) return null;
        if (future.isDone()) {
            try {
                return Futures.getDone(future);
            } catch (Exception ignored) {
                return null;
            }
        }
        long sequence = ARTWORK_SYNC_SEQUENCE.incrementAndGet();
        Handler handler = new Handler(player.getApplicationLooper());
        Executor executor = handler::post;
        Futures.addCallback(
                future,
                new FutureCallback<>() {
                    @Override
                    public void onSuccess(@Nullable Bitmap result) {
                        try {
                            if (result == null || ARTWORK_SYNC_SEQUENCE.get() != sequence) return;
                            MediaItem current = player.getCurrentMediaItem();
                            if (current == null || !Objects.equals(current.mediaId, capturedMediaId)) return;
                            syncCurrentMetadataInternal(session, null, null, result, true);
                        } catch (RuntimeException ignored) {
                            // Best-effort artwork preservation only.
                        }
                    }

                    @Override
                    public void onFailure(Throwable t) {
                        // Best-effort artwork preservation only.
                    }
                },
                executor
        );
        return null;
    }
}
