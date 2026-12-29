package io.tebex.plugin.event;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.tebex.minecraft.runtime.TebexRuntime;
import io.tebex.plugin.BungeePlatform;
import java.net.InetSocketAddress;
import java.util.UUID;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.event.PostLoginEvent;
import org.junit.jupiter.api.Test;

class BungeeJoinListenerTest {
  @Test
  void forwardsLoginIdentityAndAddressToRuntime() {
    BungeePlatform platform = mock(BungeePlatform.class);
    TebexRuntime runtime = mock(TebexRuntime.class);
    when(platform.runtime()).thenReturn(runtime);
    ProxiedPlayer player = mock(ProxiedPlayer.class);
    UUID id = UUID.randomUUID();
    when(player.getUniqueId()).thenReturn(id);
    when(player.getName()).thenReturn("JustCain");
    when(player.getAddress()).thenReturn(new InetSocketAddress("192.0.2.10", 25565));
    PostLoginEvent event = mock(PostLoginEvent.class);
    when(event.getPlayer()).thenReturn(player);

    new JoinListener(platform).onPlayerConnect(event);

    verify(runtime).onPlayerJoin("JustCain", id, "192.0.2.10");
  }
}
