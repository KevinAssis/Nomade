package dev.nomade;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.ItemArmorSlot;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import java.util.function.ToDoubleFunction;

final class HunterEquipment {
    enum Tier {
        CRUDE("Crude"), COPPER("Copper"), BRONZE("Bronze"), IRON("Iron"), THORIUM("Thorium"),
        COBALT("Cobalt"), ADAMANTITE("Adamantite"), MITHRIL("Mithril");

        final String assetSuffix;
        Tier(String assetSuffix) { this.assetSuffix = assetSuffix; }
    }

    record Chance(double base, NomadeConfig.Curve curve) {
        double at(double pressure) { return Math.min(1, base * curve.at(pressure)); }

        void validate(String name) {
            NomadeConfig.range(name, base, 0, 1);
            curve.validate();
        }
    }

    record TierRules(double minimumPressure, double swordWeight, double daggerWeight, double bowWeight,
                     double shieldWeight, double armorWeight, double damageMultiplier, NomadeConfig.Curve curve) {
        void validate(Tier tier) {
            String name = "hunter.equipment.tiers." + tier;
            NomadeConfig.range(name + ".minimumPressure", minimumPressure, 0, 100000);
            NomadeConfig.range(name + ".swordWeight", swordWeight, 0, 1000);
            NomadeConfig.range(name + ".daggerWeight", daggerWeight, 0, 1000);
            NomadeConfig.range(name + ".bowWeight", bowWeight, 0, 1000);
            NomadeConfig.range(name + ".shieldWeight", shieldWeight, 0, 1000);
            NomadeConfig.range(name + ".armorWeight", armorWeight, 0, 1000);
            NomadeConfig.range(name + ".damageMultiplier", damageMultiplier, 0.1, 10);
            curve.validate();
        }
    }

    record Rules(double beaconWeight, double timeWeight, double spawnDistanceWeight, Chance daggers, Chance bow,
                 Chance shield, Chance helmet, Chance chestplate, Chance gloves, Chance leggings, Map<Tier, TierRules> tiers) {
        Rules {
            tiers = Map.copyOf(tiers);
        }

        void validate() {
            NomadeConfig.range("hunter.equipment.beaconWeight", beaconWeight, 0, 100);
            NomadeConfig.range("hunter.equipment.timeWeight", timeWeight, 0, 100);
            NomadeConfig.range("hunter.equipment.spawnDistanceWeight", spawnDistanceWeight, 0, 100);
            daggers.validate("hunter.equipment.daggers.base");
            bow.validate("hunter.equipment.bow.base");
            shield.validate("hunter.equipment.shield.base");
            helmet.validate("hunter.equipment.helmet.base");
            chestplate.validate("hunter.equipment.chestplate.base");
            gloves.validate("hunter.equipment.gloves.base");
            leggings.validate("hunter.equipment.leggings.base");
            for (var tier : Tier.values()) Objects.requireNonNull(tiers.get(tier), "Falta o nível " + tier).validate(tier);
            if (tiers.get(Tier.CRUDE).shieldWeight > 0 || tiers.get(Tier.CRUDE).armorWeight > 0
                || tiers.get(Tier.BRONZE).shieldWeight > 0) {
                throw new IllegalArgumentException("Rústico não tem escudo nem armadura. Bronze não tem escudo.");
            }
            if (tiers.values().stream().noneMatch(tier -> tier.minimumPressure == 0 && tier.swordWeight > 0)) {
                throw new IllegalArgumentException("Deixe pelo menos um nível de espada disponível desde a pressão zero.");
            }
        }
    }

    private enum ItemType {
        SWORD("Weapon_Sword_", TierRules::swordWeight),
        DAGGERS("Weapon_Daggers_", TierRules::daggerWeight),
        BOW("Weapon_Shortbow_", TierRules::bowWeight),
        SHIELD("Weapon_Shield_", TierRules::shieldWeight),
        ARMOR("Armor_", TierRules::armorWeight);

        final String prefix;
        final ToDoubleFunction<TierRules> weight;
        ItemType(String prefix, ToDoubleFunction<TierRules> weight) {
            this.prefix = prefix;
            this.weight = weight;
        }

        String id(Tier tier) { return prefix + tier.assetSuffix; }

        boolean available(Tier tier) {
            var items = Item.getAssetMap();
            if (this == ARMOR) {
                for (var slot : ItemArmorSlot.VALUES) {
                    var item = items.getAsset(id(tier) + "_" + slot.name());
                    if (item == null || item.getArmor() == null || item.getArmor().getArmorSlot() != slot) return false;
                }
                return true;
            }
            return items.getAsset(id(tier)) != null;
        }
    }

    record Loadout(String melee, String bow, String shield, List<String> armor) {}

    private HunterEquipment() {}

    static double pressure(Rules rules, NomadeConfig.Progression progression, Expedition.Participant player, double elapsed) {
        double age = progression.time().enabled() ? progression.age(elapsed) : 0;
        double spawnDistance = progression.fromSpawn().enabled() ? progression.distance(player.spawnDistance()) : 0;
        return rules.beaconWeight * player.outside() + rules.timeWeight * age + rules.spawnDistanceWeight * spawnDistance;
    }

    static Loadout roll(Rules rules, double pressure, RandomGenerator random) {
        String melee = optional(ItemType.DAGGERS, rules.daggers, rules, pressure, random);
        if (melee == null) {
            var tier = pick(ItemType.SWORD, rules, pressure, random);
            melee = ItemType.SWORD.id(tier == null ? Tier.CRUDE : tier);
        }
        String bow = optional(ItemType.BOW, rules.bow, rules, pressure, random);
        String shield = optional(ItemType.SHIELD, rules.shield, rules, pressure, random);
        var armor = new java.util.ArrayList<String>(4);
        var tier = pick(ItemType.ARMOR, rules, pressure, random);
        if (tier != null) {
            var slots = List.of(rules.helmet, rules.chestplate, rules.gloves, rules.leggings);
            var armorSlots = List.of(ItemArmorSlot.Head, ItemArmorSlot.Chest, ItemArmorSlot.Hands, ItemArmorSlot.Legs);
            for (int i = 0; i < slots.size(); i++) {
                if (random.nextDouble() < slots.get(i).at(pressure)) armor.add(ItemType.ARMOR.id(tier) + "_" + armorSlots.get(i).name());
            }
        }
        return new Loadout(melee, bow, shield, List.copyOf(armor));
    }

    private static String optional(ItemType item, Chance chance, Rules rules, double pressure, RandomGenerator random) {
        if (random.nextDouble() >= chance.at(pressure)) return null;
        var tier = pick(item, rules, pressure, random);
        return tier == null ? null : item.id(tier);
    }

    private static Tier pick(ItemType item, Rules rules, double pressure, RandomGenerator random) {
        var tiers = Tier.values();
        var weights = new double[tiers.length];
        double total = 0;
        for (int i = 0; i < tiers.length; i++) {
            var tier = tiers[i];
            var settings = rules.tiers.get(tier);
            double base = item.weight.applyAsDouble(settings);
            if (base == 0 || pressure < settings.minimumPressure || !item.available(tier)) continue;
            double weight = base * settings.curve.at(pressure - settings.minimumPressure);
            weights[i] = weight;
            total += weight;
        }
        if (total == 0) return null;
        double draw = random.nextDouble(total);
        for (int i = 0; i < tiers.length; i++) {
            draw -= weights[i];
            if (draw < 0) return tiers[i];
        }
        for (int i = tiers.length - 1; i >= 0; i--) {
            if (weights[i] > 0) return tiers[i];
        }
        return null;
    }

    static void equip(Ref<EntityStore> actor, Store<EntityStore> store, Rules rules, double pressure) {
        var loadout = roll(rules, pressure, ThreadLocalRandom.current());
        var hotbar = store.getComponent(actor, InventoryComponent.Hotbar.getComponentType());
        if (hotbar != null) {
            hotbar.getInventory().setItemStackForSlot((short) 0, new ItemStack(loadout.melee));
            hotbar.getInventory().setItemStackForSlot((short) 1, loadout.bow == null ? ItemStack.EMPTY : new ItemStack(loadout.bow));
            hotbar.setActiveSlot((byte) 0, actor, store);
        }
        if (loadout.shield != null) {
            var utility = store.ensureAndGetComponent(actor, InventoryComponent.Utility.getComponentType());
            utility.ensureCapacity((short) 1, List.of());
            utility.getInventory().setItemStackForSlot((short) 0, new ItemStack(loadout.shield));
            utility.setActiveSlot(InventoryComponent.INACTIVE_SLOT_INDEX, actor, store);
        }
        if (!loadout.armor.isEmpty()) {
            var armor = store.ensureAndGetComponent(actor, InventoryComponent.Armor.getComponentType());
            armor.ensureCapacity((short) ItemArmorSlot.VALUES.length, List.of());
            for (String id : loadout.armor) {
                var item = new ItemStack(id);
                var slot = item.getItem().getArmor().getArmorSlot();
                armor.getInventory().setItemStackForSlot((short) slot.ordinal(), item);
            }
        }
    }

    static ItemStack itemAt(InventoryComponent inventory, short slot) {
        return inventory == null || inventory.getInventory().getCapacity() <= slot ? null
            : inventory.getInventory().getItemStack(slot);
    }

    static double damageMultiplier(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> attacker,
                                   Rules rules, boolean projectile) {
        var inventory = accessor.getComponent(attacker, InventoryComponent.Hotbar.getComponentType());
        var item = itemAt(inventory, (short) (projectile ? 1 : 0));
        if (ItemStack.isEmpty(item)) return 1;
        for (var tier : Tier.values()) {
            String id = item.getItemId();
            if (projectile ? id.equals(ItemType.BOW.id(tier))
                : id.equals(ItemType.SWORD.id(tier)) || id.equals(ItemType.DAGGERS.id(tier))) {
                return rules.tiers.get(tier).damageMultiplier;
            }
        }
        return 1;
    }
}
