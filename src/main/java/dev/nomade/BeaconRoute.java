package dev.nomade;

import java.util.Random;

final class BeaconRoute {
    record Point(double x, double y, double z, long leg, double phase) {
        double distance(double otherX, double otherZ) { return Math.hypot(x - otherX, z - otherZ); }

        boolean valid() {
            return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Double.isFinite(phase) && phase >= 0 && leg >= 0;
        }
    }
    record Forecast(double heading, double inSeconds, boolean stationary) {}

    private final NomadeConfig.Beacon config;
    private final NomadeConfig.Origin origin;
    private final long seed;
    private final double straightHeading;

    BeaconRoute(NomadeConfig.Beacon config, NomadeConfig.Origin spawn, long seed) {
        this.config = config;
        this.seed = seed;
        origin = config.origin() == null ? spawn : config.origin();
        straightHeading = origin.distance(spawn.x(), spawn.z()) < .001 ? config.initialHeading()
            : Math.toDegrees(Math.atan2(origin.x() - spawn.x(), spawn.z() - origin.z()));
    }

    Point initial(double elapsed) {
        return config.route() == NomadeConfig.Route.COMET ? comet(elapsed)
            : new Point(origin.x(), origin.y(), origin.z(), 0, 0);
    }

    Point advance(Point point, double seconds, double elapsed) {
        return switch (config.route()) {
            case STATIONARY -> point;
            case STRAIGHT -> move(point, straightHeading, seconds, 0, 0);
            case COMET -> comet(elapsed);
            case RANDOM_LEGS, ZIGZAG -> advanceLegs(point, seconds);
        };
    }

    Forecast forecast(Point point, double elapsed) {
        if (config.route() == NomadeConfig.Route.STATIONARY
            || config.route() != NomadeConfig.Route.COMET && config.speed() == 0) {
            return new Forecast(0, 0, true);
        }
        return switch (config.route()) {
            case STRAIGHT -> new Forecast(straightHeading, 0, false);
            case COMET -> {
                double interval = config.orbit().previewSeconds();
                double in = interval - elapsed % interval;
                var future = comet(elapsed + in);
                var after = comet(elapsed + in + .1);
                yield new Forecast(Math.toDegrees(Math.atan2(after.x - future.x, future.z - after.z)), in, false);
            }
            case ZIGZAG, RANDOM_LEGS -> new Forecast(heading(point.leg + 1), config.legSeconds() - point.phase, false);
            case STATIONARY -> throw new IllegalStateException("Rota parada já tratada");
        };
    }

    private Point advanceLegs(Point point, double seconds) {
        double length = config.legSeconds();
        long leg = point.leg + (long) (point.phase / length);
        double phase = point.phase % length;
        while (seconds > 0) {
            double slice = Math.min(seconds, length - phase);
            point = move(point, heading(leg), slice, leg, phase);
            seconds -= slice;
            phase += slice;
            if (phase >= length) {
                leg++;
                phase = 0;
            }
        }
        return new Point(point.x, point.y, point.z, leg, phase);
    }

    private double heading(long leg) {
        return config.initialHeading() + switch (config.route()) {
            case ZIGZAG -> leg % 2 == 0 ? config.turnDegrees() : -config.turnDegrees();
            case RANDOM_LEGS -> leg == 0 ? 0 : (new Random(seed ^ (leg * 0x9e3779b97f4a7c15L))
                .nextDouble() * 2 - 1) * config.turnDegrees();
            default -> 0;
        };
    }

    private Point move(Point from, double heading, double seconds, long leg, double phase) {
        double radians = Math.toRadians(heading);
        return new Point(from.x + Math.sin(radians) * seconds * config.speed(), from.y,
            from.z - Math.cos(radians) * seconds * config.speed(), leg, phase);
    }

    private Point comet(double elapsed) {
        var orbit = config.orbit();
        double orbits = elapsed / orbit.periodSeconds();
        double angle = Math.TAU * (orbits % 1);
        double limit = orbit.maxApoapsis() - orbit.apoapsis();
        // Exponential approach to the maximum keeps the radial expansion smooth at all ages.
        double growth = limit == 0 ? 0 : limit * -Math.expm1(-orbit.growthPerOrbit() * orbits / limit);
        double near = orbit.periapsis() + growth * orbit.periapsisGrowthFraction();
        double far = orbit.apoapsis() + growth;
        double radius = near + (far - near) * (.5 - .5 * Math.cos(angle));
        double bearing = Math.toRadians(config.initialHeading()) + angle;
        return new Point(origin.x() + Math.sin(bearing) * radius, origin.y(), origin.z() - Math.cos(bearing) * radius,
            (long) orbits, elapsed % orbit.periodSeconds());
    }
}
