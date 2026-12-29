package io.tebex.plugin.compat;

import io.tebex.minecraft.util.MaterialResolver;
import java.util.Optional;
import net.minecraft.util.datafix.fixes.ItemIdFix;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** Variant-local registry adapter backed by the platform-neutral material resolver. */
public final class ItemUtil {
  private static final MaterialResolver<Item> ITEMS =
      new MaterialResolver<>(ItemUtil::findIcon, ItemIdFix::getItem);

  private ItemUtil() {}

  /** Blocks without an item form, such as water, resolve to air and would leave an empty slot. */
  private static Optional<Item> findIcon(String id) {
    return NativeVersion.findItem(id).filter(item -> item != Items.AIR);
  }

  public static Optional<Item> fromString(String value) {
    return ITEMS.resolve(value);
  }
}
