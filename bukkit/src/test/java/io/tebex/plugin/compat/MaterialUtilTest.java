package io.tebex.plugin.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MaterialUtilTest {
  /** Stores stacks as a 1.8 server does: block-only materials silently become an empty slot. */
  @BeforeEach
  void startServer() throws Exception {
    Inventory inventory = mock(Inventory.class);
    doAnswer(
            call -> {
              ItemStack stack = call.getArgument(1);
              boolean blockOnly = stack.getType() == Material.WATER;
              when(inventory.getItem(0)).thenReturn(blockOnly ? null : stack);
              return null;
            })
        .when(inventory)
        .setItem(anyInt(), any());
    Server server = mock(Server.class);
    when(server.createInventory(null, 9)).thenReturn(inventory);
    setServer(server);
  }

  @AfterEach
  void stopServer() throws Exception {
    setServer(null);
  }

  @Test
  void resolvesItems() {
    assertEquals(Optional.of(Material.DIAMOND), MaterialUtil.fromString("minecraft:diamond"));
    assertEquals(Optional.of(Material.DIAMOND), MaterialUtil.fromString("264"));
  }

  @Test
  void rejectsAirAndBlockOnlyMaterialsSoTheMenuUsesItsFallback() {
    assertFalse(MaterialUtil.fromString("air").isPresent());
    assertFalse(MaterialUtil.fromString("minecraft:air").isPresent());
    assertFalse(MaterialUtil.fromString("0").isPresent());
    assertFalse(MaterialUtil.fromString("water").isPresent());
  }

  private static void setServer(Server server) throws Exception {
    Field field = Bukkit.class.getDeclaredField("server");
    field.setAccessible(true);
    field.set(null, server);
  }
}
