package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.SignInService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs.ProfileChangeListener;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import io.reactivex.disposables.Disposable;

public class SubscribedChannelData implements ProfileChangeListener {
    private static final String TAG = SubscribedChannelData.class.getSimpleName();
    private static final String CHILD_MODE_SUBSCRIBED_ONLY = "child_mode_subscribed_only";
    private static final int MAX_SYNC_PAGES = 20;

    @SuppressLint("StaticFieldLeak")
    private static SubscribedChannelData sInstance;
    private static Boolean sSignedInOverride;

    private final AppPrefs mPrefs;
    private final List<ChannelEntry> mChannels = new ArrayList<>();
    private final Set<String> mChannelIds = new HashSet<>();
    private final Set<String> mChannelNames = new HashSet<>();
    private final Runnable mPersistStateInt = this::persistStateInt;
    private boolean mIsSubscribedOnlyEnabled;
    private Disposable mSyncAction;

    public interface SyncCallback {
        void onSyncComplete(int channelCount, boolean signedIn);
        void onSyncError(Throwable error);
    }

    public static class ChannelEntry {
        public String channelId;
        public String channelName;

        public ChannelEntry(String channelId, String channelName) {
            this.channelId = normalizeId(channelId);
            this.channelName = trimOrNull(channelName);
        }

        public static ChannelEntry fromString(String specs) {
            String[] split = Helpers.splitObj(specs);

            if (split == null || split.length != 2) {
                return null;
            }

            String id = normalizeId(Helpers.parseStr(split[0]));
            String name = trimOrNull(Helpers.parseStr(split[1]));

            if (id == null && name == null) {
                return null;
            }

            return new ChannelEntry(id, name);
        }

        @NonNull
        @Override
        public String toString() {
            return Helpers.mergeObj(channelId, channelName);
        }
    }

    private SubscribedChannelData(Context context) {
        mPrefs = AppPrefs.instance(context);
        if (mPrefs != null) {
            mPrefs.addListener(this);
            restoreState();
        }
    }

    public static SubscribedChannelData instance(Context context) {
        if (sInstance == null && context != null) {
            sInstance = new SubscribedChannelData(context.getApplicationContext());
        }

        return sInstance;
    }

    /**
     * Active only when BOTH Child Mode and the Subscribed-Only toggle are enabled.
     */
    public static boolean isFilterActive(Context context) {
        if (context == null) {
            return false;
        }

        GeneralData generalData = GeneralData.instance(context);
        SubscribedChannelData subscribedData = instance(context);

        return generalData != null
                && subscribedData != null
                && generalData.isChildModeEnabled()
                && subscribedData.isSubscribedOnlyEnabled();
    }

    public static boolean isSignedIn() {
        if (sSignedInOverride != null) {
            return sSignedInOverride;
        }

        try {
            SignInService signInService = YouTubeServiceManager.instance().getSignInService();
            return signInService != null && signInService.isSigned();
        } catch (Throwable e) {
            Log.e(TAG, "isSignedIn error: %s", e.getMessage());
            return false;
        }
    }

    static void setSignedInOverride(Boolean signedIn) {
        sSignedInOverride = signedIn;
    }

    public boolean isSubscribedOnlyEnabled() {
        return mIsSubscribedOnlyEnabled;
    }

    public void setSubscribedOnlyEnabled(boolean enabled) {
        mIsSubscribedOnlyEnabled = enabled;
        persistToggleInt();
    }

    public synchronized boolean isChannelSubscribed(String channelId, String channelName) {
        if (mChannels.isEmpty()) {
            return false;
        }

        String normalizedId = normalizeId(channelId);
        if (normalizedId != null && mChannelIds.contains(normalizedId)) {
            return true;
        }

        String normalizedName = normalizeName(channelName);
        return normalizedName != null && mChannelNames.contains(normalizedName);
    }

    public synchronized int getChannelCount() {
        return mChannels.size();
    }

    public synchronized boolean isEmpty() {
        return mChannels.isEmpty();
    }

    public synchronized void addChannel(String channelId, String channelName) {
        String normId = normalizeId(channelId);
        String cleanName = trimOrNull(channelName);
        String normName = normalizeName(cleanName);

        if (normId == null && normName == null) {
            return;
        }

        ChannelEntry matched = null;
        for (ChannelEntry entry : mChannels) {
            boolean idMatches = normId != null && normId.equals(entry.channelId);
            boolean nameMatches = normName != null && normName.equals(normalizeName(entry.channelName));
            if (idMatches || nameMatches) {
                matched = entry;
                break;
            }
        }

        if (matched != null) {
            boolean changed = false;
            if (normId != null && !normId.equals(matched.channelId)) {
                matched.channelId = normId;
                changed = true;
            }
            if (cleanName != null && !cleanName.equals(matched.channelName)) {
                matched.channelName = cleanName;
                changed = true;
            }
            if (!changed) {
                return;
            }
        } else {
            mChannels.add(new ChannelEntry(normId, cleanName));
        }

        rebuildLookupSets();
        persistState();
    }

    public synchronized void removeChannel(String channelId, String channelName) {
        String normId = normalizeId(channelId);
        String normName = normalizeName(channelName);

        if ((normId == null && normName == null) || mChannels.isEmpty()) {
            return;
        }

        boolean removed = false;
        Iterator<ChannelEntry> iterator = mChannels.iterator();
        while (iterator.hasNext()) {
            ChannelEntry entry = iterator.next();
            boolean idMatches = normId != null && normId.equals(entry.channelId);
            boolean nameMatches = normName != null && normName.equals(normalizeName(entry.channelName));
            if (idMatches || nameMatches) {
                iterator.remove();
                removed = true;
            }
        }

        if (removed) {
            rebuildLookupSets();
            persistState();
        }
    }

    public synchronized void replaceChannels(List<ChannelEntry> channels) {
        mChannels.clear();

        if (channels != null) {
            Set<String> seenIds = new HashSet<>();
            Set<String> seenNames = new HashSet<>();
            for (ChannelEntry entry : channels) {
                if (entry == null) {
                    continue;
                }
                String normId = normalizeId(entry.channelId);
                String cleanName = trimOrNull(entry.channelName);
                String normName = normalizeName(cleanName);
                if (normId == null && normName == null) {
                    continue;
                }
                if ((normId != null && seenIds.contains(normId)) ||
                        (normId == null && normName != null && seenNames.contains(normName))) {
                    continue;
                }
                if (normId != null) {
                    seenIds.add(normId);
                }
                if (normName != null) {
                    seenNames.add(normName);
                }
                mChannels.add(new ChannelEntry(normId, cleanName));
            }
        }

        rebuildLookupSets();
        persistChannelsInt();
    }

    public void addChannelsFromGroup(MediaGroup group) {
        if (group == null || group.getMediaItems() == null) {
            return;
        }

        for (MediaItem item : group.getMediaItems()) {
            if (item == null) {
                continue;
            }
            String channelId = item.getChannelId();
            String channelName = !TextUtils.isEmpty(item.getTitle()) ? item.getTitle() : item.getAuthor();
            addChannel(channelId, channelName);
        }
    }

    public synchronized void clear() {
        mChannels.clear();
        mChannelIds.clear();
        mChannelNames.clear();
        persistChannelsInt();
    }

    public void sync() {
        sync(null);
    }

    public void sync(SyncCallback callback) {
        RxHelper.disposeActions(mSyncAction);

        if (!isSignedIn()) {
            clear();
            if (callback != null) {
                callback.onSyncComplete(0, false);
            }
            return;
        }

        ContentService contentService = YouTubeServiceManager.instance().getContentService();
        if (contentService == null) {
            if (callback != null) {
                callback.onSyncError(new IllegalStateException("ContentService unavailable"));
            }
            return;
        }

        List<ChannelEntry> staged = new ArrayList<>();
        mSyncAction = contentService.getSubscribedChannelsObserve()
                .subscribe(
                        mediaGroup -> handleSyncPage(contentService, mediaGroup, staged, 1, callback),
                        error -> {
                            Log.e(TAG, "Subscribed channels sync error: %s", error.getMessage());
                            if (callback != null) {
                                callback.onSyncError(error);
                            }
                        }
                );
    }

    private void handleSyncPage(
            ContentService contentService,
            MediaGroup mediaGroup,
            List<ChannelEntry> staged,
            int pageNum,
            SyncCallback callback
    ) {
        if (mediaGroup != null && mediaGroup.getMediaItems() != null) {
            for (MediaItem item : mediaGroup.getMediaItems()) {
                if (item == null) {
                    continue;
                }
                String channelId = item.getChannelId();
                String channelName = !TextUtils.isEmpty(item.getTitle()) ? item.getTitle() : item.getAuthor();
                if (normalizeId(channelId) != null || normalizeName(channelName) != null) {
                    staged.add(new ChannelEntry(channelId, channelName));
                }
            }
        }

        if (mediaGroup != null && mediaGroup.getNextPageKey() != null && pageNum < MAX_SYNC_PAGES) {
            mSyncAction = contentService.continueGroupObserve(mediaGroup)
                    .subscribe(
                            nextGroup -> handleSyncPage(contentService, nextGroup, staged, pageNum + 1, callback),
                            error -> {
                                Log.e(TAG, "Subscribed channels continuation sync error: %s", error.getMessage());
                                // Keep whatever pages were already collected if non-empty, otherwise preserve existing cache
                                if (!staged.isEmpty()) {
                                    replaceChannels(staged);
                                }
                                if (callback != null) {
                                    callback.onSyncError(error);
                                }
                            }
                    );
        } else {
            replaceChannels(staged);
            if (callback != null) {
                callback.onSyncComplete(getChannelCount(), true);
            }
        }
    }

    private synchronized void rebuildLookupSets() {
        mChannelIds.clear();
        mChannelNames.clear();

        for (ChannelEntry entry : mChannels) {
            if (entry.channelId != null) {
                mChannelIds.add(entry.channelId);
            }
            String normName = normalizeName(entry.channelName);
            if (normName != null) {
                mChannelNames.add(normName);
            }
        }
    }

    private synchronized void restoreState() {
        if (mPrefs == null) {
            return;
        }

        String toggleRaw = mPrefs.getProfileData(CHILD_MODE_SUBSCRIBED_ONLY);
        String[] toggleSplit = Helpers.splitData(toggleRaw);
        mIsSubscribedOnlyEnabled = Helpers.parseBoolean(toggleSplit, 0, false);

        String channelsRaw = mPrefs.getSubscribedChannelData();
        String[] channelsSplit = Helpers.splitData(channelsRaw);

        mChannels.clear();
        List<ChannelEntry> parsed = Helpers.parseList(channelsSplit, 0, ChannelEntry::fromString);
        if (parsed != null) {
            for (ChannelEntry entry : parsed) {
                if (entry != null) {
                    mChannels.add(entry);
                }
            }
        }

        rebuildLookupSets();
    }

    public void persistNow() {
        Utils.post(mPersistStateInt);
    }

    private void persistState() {
        Utils.postDelayed(mPersistStateInt, 10_000);
    }

    private synchronized void persistStateInt() {
        persistToggleInt();
        persistChannelsInt();
    }

    private synchronized void persistToggleInt() {
        if (mPrefs != null) {
            mPrefs.setProfileData(CHILD_MODE_SUBSCRIBED_ONLY, Helpers.mergeData(mIsSubscribedOnlyEnabled, null));
        }
    }

    private synchronized void persistChannelsInt() {
        if (mPrefs != null) {
            mPrefs.setSubscribedChannelData(Helpers.mergeData(mChannels, null));
        }
    }

    @Override
    public void onProfileChanged() {
        Utils.removeCallbacks(mPersistStateInt);
        RxHelper.disposeActions(mSyncAction);
        restoreState();
        if (mIsSubscribedOnlyEnabled) {
            sync();
        }
    }

    private static String normalizeId(String channelId) {
        if (channelId == null) {
            return null;
        }
        String trimmed = channelId.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String trimOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String normalizeName(String channelName) {
        if (channelName == null) {
            return null;
        }
        String trimmed = channelName.trim();
        return trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
    }
}
