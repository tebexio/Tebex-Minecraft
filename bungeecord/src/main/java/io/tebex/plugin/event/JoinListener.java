package io.tebex.plugin.event;

import io.tebex.plugin.BungeePlatform;
import java.util.UUID;
import net.md_5.bungee.api.event.PostLoginEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;

public class JoinListener implements Listener {
  private final BungeePlatform platform;

  public JoinListener(BungeePlatform platform) {
    this.platform = platform;
  }

  /** Login is too early: the proxy has not registered the player, so they still look offline. */
  @EventHandler
  public void onPlayerConnect(PostLoginEvent event) {
    UUID uuid = event.getPlayer().getUniqueId();
    String name = event.getPlayer().getName();

    platform
        .runtime()
        .onPlayerJoin(name, uuid, event.getPlayer().getAddress().getAddress().getHostAddress());
  }
}
