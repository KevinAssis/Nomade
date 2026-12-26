package dev.nomade;

import com.hypixel.hytale.server.npc.corecomponents.entity.SensorEntityBase;
import com.hypixel.hytale.server.npc.corecomponents.entity.SensorPlayer;
import com.hypixel.hytale.server.npc.corecomponents.entity.SensorTarget;
import com.hypixel.hytale.server.npc.corecomponents.entity.filters.EntityFilterLineOfSight;
import com.hypixel.hytale.server.npc.corecomponents.entity.filters.EntityFilterViewSector;
import com.hypixel.hytale.server.npc.role.Role;
import com.hypixel.hytale.server.npc.role.support.EntityList;
import com.hypixel.hytale.server.npc.role.support.PositionCache;
import com.hypixel.hytale.server.npc.util.IAnnotatedComponent;
import com.hypixel.hytale.server.npc.util.IAnnotatedComponentCollection;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;

final class CreatureVision {
    // EntityList squares distances as ints.
    private static final int MAX_NATIVE_RANGE = 46_340;
    private static final Field ENTITY_RANGE = field(SensorEntityBase.class, "range");
    private static final Field TARGET_RANGE = field(SensorTarget.class, "range");
    private static final Field VIEW_CONE = field(EntityFilterViewSector.class, "viewCone");

    private record Range(Object sensor, Field field, double original) {}
    private record Sector(EntityFilterViewSector filter, float original) {}
    private record Search(EntityList list, int sorted, int unsorted, int avoidance, int[] buckets) {
        Search(EntityList list) {
            this(list, list.getMaxDistanceSorted(), list.getMaxDistanceUnsorted(), list.getMaxDistanceAvoidance(),
                list.getBucketRanges().toIntArray());
        }

        void apply(double factor) {
            list.reset();
            list.requireDistanceSorted((int) Math.ceil(distance(sorted, factor)));
            list.requireDistanceUnsorted((int) Math.ceil(distance(unsorted, factor)));
            list.requireDistanceAvoidance(avoidance);
            for (int bucket : buckets) {
                if (!list.getBucketRanges().contains(bucket)) list.getBucketRanges().add(bucket);
            }
            list.getBucketRanges().sort(null);
            list.finalizeConfiguration();
        }
    }

    private final Role role;
    private final PositionCache cache;
    private final Search players;
    private final Search npcs;
    private final ArrayList<Range> ranges = new ArrayList<>();
    private final ArrayList<Sector> sectors = new ArrayList<>();
    private double applied = 1;

    CreatureVision(Role role, PositionCache cache) {
        this.role = role;
        this.cache = cache;
        players = new Search(cache.getPlayers());
        npcs = new Search(cache.getNpcs());
        var visited = Collections.newSetFromMap(new IdentityHashMap<IAnnotatedComponent, Boolean>());
        collect(role.getRootInstruction(), visited);
    }

    boolean matches(Role role, PositionCache cache) { return this.role == role && this.cache == cache; }

    private void collect(IAnnotatedComponent component, java.util.Set<IAnnotatedComponent> visited) {
        if (!(component instanceof IAnnotatedComponentCollection group) || !visited.add(component)) return;
        if (component instanceof SensorEntityBase || component instanceof SensorTarget) {
            boolean visual = component instanceof SensorPlayer;
            for (int i = 0; i < group.componentCount(); i++) {
                var filter = group.getComponent(i);
                if (filter instanceof EntityFilterLineOfSight || filter instanceof EntityFilterViewSector) visual = true;
                if (filter instanceof EntityFilterViewSector sector && sector.getViewAngle() > 0) {
                    sectors.add(new Sector(sector, sector.getViewAngle()));
                }
            }
            if (visual) {
                var field = component instanceof SensorTarget ? TARGET_RANGE : ENTITY_RANGE;
                try {
                    ranges.add(new Range(component, field, field.getDouble(component)));
                } catch (IllegalAccessException failure) {
                    throw new IllegalStateException("Could not read a Hytale vision sensor", failure);
                }
            }
        }
        for (int i = 0; i < group.componentCount(); i++) collect(group.getComponent(i), visited);
    }

    void apply(double factor) {
        if (factor == applied || ranges.isEmpty() && sectors.isEmpty()) return;
        try {
            for (var range : ranges) range.field.setDouble(range.sensor, distance(range.original, factor));
            for (var sector : sectors) VIEW_CONE.setFloat(sector.filter, (float) Math.min(Math.PI * 2, sector.original * factor));
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException("Could not adjust a Hytale vision sensor", failure);
        }
        players.apply(factor);
        npcs.apply(factor);
        cache.resetPositionCacheNextUpdate();
        applied = factor;
    }

    static double distance(double base, double factor) {
        return base > 0 ? Math.max(base, Math.min(MAX_NATIVE_RANGE, base * factor)) : base;
    }

    private static Field field(Class<?> owner, String name) {
        try {
            var field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }
}
