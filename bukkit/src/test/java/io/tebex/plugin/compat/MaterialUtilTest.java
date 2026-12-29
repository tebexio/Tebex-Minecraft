package io.tebex.plugin.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Optional;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

class MaterialUtilTest {
  @Test
  void resolvesItemsAndRejectsAirSoTheMenuUsesItsFallback() {
    assertEquals(Optional.of(Material.DIAMOND), MaterialUtil.fromString("minecraft:diamond"));
    assertEquals(Optional.of(Material.DIAMOND), MaterialUtil.fromString("264"));
    assertFalse(MaterialUtil.fromString("air").isPresent());
    assertFalse(MaterialUtil.fromString("minecraft:air").isPresent());
    assertFalse(MaterialUtil.fromString("0").isPresent());
  }
}
