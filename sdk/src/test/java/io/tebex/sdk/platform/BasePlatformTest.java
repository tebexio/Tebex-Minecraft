package io.tebex.sdk.platform;

import io.tebex.sdk.triage.EnumEventLevel;
import io.tebex.sdk.triage.PluginEvent;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BasePlatformTest {
    @Test
    void performCheck() {
    }

    @Test
    void testPerformCheck() {
    }

    @Test
    void handleOnlineCommands() {
    }

    @Test
    void getPlayerId() {
    }

    @Test
    void processOnlineCommands() {
    }

    @Test
    void handleOfflineCommands() {
    }

    @Test
    void deleteCompletedCommands() {
    }

    @Test
    void refreshListings() {
    }

    @Test
    void getQueuedPlayers() {
    }

    @Test
    void setStoreInfo() {
    }

    @Test
    void getStoreInformation() {
    }

    @Test
    void setStoreCategories() {
    }

    @Test
    void getStoreCategories() {
    }

    @Test
    void getStoreServer() {
    }

    @Test
    void getStore() {
    }

    @Test
    void getStoreType() {
    }

    @Test
    void getJoinEvents() {
    }

    @Test
    void createJoinEvent() {
    }

    @Test
    void clearSelectedPluginEvents() {
    }

    @Test
    void clearingUploadedPluginEventsPreservesNewEvents() {
        MockPluginPlatform platform = new MockPluginPlatform();
        platform.config.setAutoReportEnabled(true);
        platform.createPluginEvent(EnumEventLevel.INFO, "first");
        List<PluginEvent> uploaded = platform.getPluginEvents();

        platform.createPluginEvent(EnumEventLevel.INFO, "second");
        List<PluginEvent> queued = platform.getPluginEvents();
        platform.clearPluginEvents(uploaded);

        assertEquals(1, uploaded.size());
        assertEquals(1, platform.getPluginEvents().size());
        assertSame(queued.get(1), platform.getPluginEvents().get(0));
    }
}
