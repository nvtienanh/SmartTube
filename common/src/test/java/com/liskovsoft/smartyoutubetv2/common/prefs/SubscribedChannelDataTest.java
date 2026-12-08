package com.liskovsoft.smartyoutubetv2.common.prefs;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SubscribedChannelDataTest {
    private SubscribedChannelData mSubscribedData;
    private GeneralData mGeneralData;

    @Before
    public void setUp() {
        GlobalPreferences.instance(RuntimeEnvironment.application);
        mGeneralData = GeneralData.instance(RuntimeEnvironment.application);
        mGeneralData.setChildModeEnabled(false);

        mSubscribedData = SubscribedChannelData.instance(RuntimeEnvironment.application);
        mSubscribedData.setSubscribedOnlyEnabled(false);
        mSubscribedData.clear();
        SubscribedChannelData.setSignedInOverride(true);
    }

    @After
    public void tearDown() {
        SubscribedChannelData.setSignedInOverride(null);
        mGeneralData.setChildModeEnabled(false);
        mSubscribedData.setSubscribedOnlyEnabled(false);
        mSubscribedData.clear();
    }

    @Test
    public void testFilterActiveRequiresBothChildModeAndToggle() {
        assertFalse(SubscribedChannelData.isFilterActive(RuntimeEnvironment.application));

        mGeneralData.setChildModeEnabled(true);
        assertFalse(SubscribedChannelData.isFilterActive(RuntimeEnvironment.application));

        mSubscribedData.setSubscribedOnlyEnabled(true);
        assertTrue(SubscribedChannelData.isFilterActive(RuntimeEnvironment.application));

        mGeneralData.setChildModeEnabled(false);
        assertFalse(SubscribedChannelData.isFilterActive(RuntimeEnvironment.application));
    }

    @Test
    public void testEmptyCacheIsStrictFailClosed() {
        assertFalse(mSubscribedData.isChannelSubscribed("UC123", "Kids Channel"));
    }

    @Test
    public void testMatchByChannelIdAndNormalizedName() {
        mSubscribedData.addChannel("UC_KIDS_1", "  Kids Learning TV  ");

        assertTrue(mSubscribedData.isChannelSubscribed("UC_KIDS_1", null));
        assertTrue(mSubscribedData.isChannelSubscribed(null, "kids learning tv"));
        assertTrue(mSubscribedData.isChannelSubscribed("UC_OTHER", "KIDS LEARNING TV"));
        assertFalse(mSubscribedData.isChannelSubscribed("UC_OTHER", "Random Channel"));
    }

    @Test
    public void testRemoveByChannelIdAlsoInvalidatesChannelName() {
        mSubscribedData.addChannel("UC_KIDS_1", "Kids Learning TV");
        assertTrue(mSubscribedData.isChannelSubscribed(null, "Kids Learning TV"));

        mSubscribedData.removeChannel("UC_KIDS_1", null);

        assertFalse(mSubscribedData.isChannelSubscribed("UC_KIDS_1", null));
        assertFalse(mSubscribedData.isChannelSubscribed(null, "Kids Learning TV"));
        assertTrue(mSubscribedData.isEmpty());
    }

    @Test
    public void testReplaceChannelsDeduplicatesAndSwapsAtomically() {
        mSubscribedData.addChannel("UC_OLD", "Old Channel");

        mSubscribedData.replaceChannels(Arrays.asList(
                new SubscribedChannelData.ChannelEntry("UC_NEW_1", "Channel One"),
                new SubscribedChannelData.ChannelEntry("UC_NEW_1", "Channel One Duplicate"),
                new SubscribedChannelData.ChannelEntry("UC_NEW_2", "Channel Two")
        ));

        assertEquals(2, mSubscribedData.getChannelCount());
        assertFalse(mSubscribedData.isChannelSubscribed("UC_OLD", "Old Channel"));
        assertTrue(mSubscribedData.isChannelSubscribed("UC_NEW_1", null));
        assertTrue(mSubscribedData.isChannelSubscribed(null, "channel two"));
    }

    @Test
    public void testVideoGroupFiltersUnsubscribedVideosWhenActive() {
        mGeneralData.setChildModeEnabled(true);
        mSubscribedData.setSubscribedOnlyEnabled(true);
        mSubscribedData.addChannel("UC_SUB", "Subscribed Kids");

        VideoGroup group = new VideoGroup();
        group.setType(MediaGroup.TYPE_HISTORY);

        Video subscribedById = new Video();
        subscribedById.videoId = "v1";
        subscribedById.title = "ABC Song";
        subscribedById.channelId = "UC_SUB";

        Video subscribedByName = new Video();
        subscribedByName.videoId = "v2";
        subscribedByName.title = "123 Song";
        subscribedByName.author = "Subscribed Kids";

        Video unsubscribed = new Video();
        unsubscribed.videoId = "v3";
        unsubscribed.title = "Random Unsubscribed Video";
        unsubscribed.channelId = "UC_UNSUB";
        unsubscribed.author = "Random Creator";

        group.add(subscribedById);
        group.add(subscribedByName);
        group.add(unsubscribed);

        assertEquals(2, group.getSize());
        assertEquals("v1", group.get(0).videoId);
        assertEquals("v2", group.get(1).videoId);
    }

    @Test
    public void testVideoGroupFailClosedWhenSignedOut() {
        mGeneralData.setChildModeEnabled(true);
        mSubscribedData.setSubscribedOnlyEnabled(true);
        mSubscribedData.addChannel("UC_SUB", "Subscribed Kids");
        SubscribedChannelData.setSignedInOverride(false);

        VideoGroup group = new VideoGroup();
        group.setType(MediaGroup.TYPE_HISTORY);

        Video video = new Video();
        video.videoId = "v1";
        video.title = "ABC Song";
        video.channelId = "UC_SUB";
        video.author = "Subscribed Kids";

        group.add(video);

        assertEquals(0, group.getSize());
    }

    @Test
    public void testVideoGroupAllowsChaptersSubscriptionsAndPlaylistContainers() {
        mGeneralData.setChildModeEnabled(true);
        mSubscribedData.setSubscribedOnlyEnabled(true);

        // Chapters are always allowed
        VideoGroup chapterGroup = new VideoGroup();
        Video chapter = new Video();
        chapter.isChapter = true;
        chapter.title = "Chapter 1";
        chapterGroup.add(chapter);
        assertEquals(1, chapterGroup.getSize());

        // TYPE_SUBSCRIPTIONS feed items are allowed when signed in
        VideoGroup subsGroup = new VideoGroup();
        subsGroup.setType(MediaGroup.TYPE_SUBSCRIPTIONS);
        Video subFeedVideo = new Video();
        subFeedVideo.videoId = "v_sub";
        subFeedVideo.title = "New Upload";
        subsGroup.add(subFeedVideo);
        assertEquals(1, subsGroup.getSize());

        // TYPE_USER_PLAYLISTS container cards are allowed, but unsubscribed videos inside rows are blocked
        VideoGroup playlistGrid = new VideoGroup();
        playlistGrid.setType(MediaGroup.TYPE_USER_PLAYLISTS);
        Video playlistCard = new Video();
        playlistCard.playlistId = "PL_KIDS";
        playlistCard.title = "Kids Playlist";
        playlistGrid.add(playlistCard);
        assertEquals(1, playlistGrid.getSize());

        Video unsubPlaylistVideo = new Video();
        unsubPlaylistVideo.videoId = "v_unsub";
        unsubPlaylistVideo.playlistId = "PL_KIDS";
        unsubPlaylistVideo.author = "Not Subscribed";
        playlistGrid.add(unsubPlaylistVideo);
        assertEquals(1, playlistGrid.getSize());
    }

    @Test
    public void testSubscribedChannelContextAllowsAuthorlessUploadsOnly() {
        mGeneralData.setChildModeEnabled(true);
        mSubscribedData.setSubscribedOnlyEnabled(true);
        mSubscribedData.addChannel("UC_SUB", "Subscribed Kids");

        VideoGroup channelUploads = new VideoGroup();
        channelUploads.setType(MediaGroup.TYPE_CHANNEL_UPLOADS);
        channelUploads.setSubscribedChannelContext(true);

        Video authorlessUpload = new Video();
        authorlessUpload.videoId = "v_upload";
        authorlessUpload.title = "Channel Upload";
        authorlessUpload.secondTitle = "1.2M views";

        Video explicitUnsubscribed = new Video();
        explicitUnsubscribed.videoId = "v_other";
        explicitUnsubscribed.title = "Other Channel Video";
        explicitUnsubscribed.author = "Other Channel";

        channelUploads.add(authorlessUpload);
        channelUploads.add(explicitUnsubscribed);

        assertEquals(1, channelUploads.getSize());
        assertEquals("v_upload", channelUploads.get(0).videoId);
    }
}
