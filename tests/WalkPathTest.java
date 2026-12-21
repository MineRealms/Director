package director.actors;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Synthetic collision fixtures; no server or renderer required. */
public final class WalkPathTest {
    private static final Vec3 START = new Vec3(0.5, 0, 0.5);

    private static final class Map implements WalkPath.Terrain {
        final List<AABB> solids = new ArrayList<>();
        AABB bounds = new AABB(-4, -4, -3, 10, 6, 4);
        int queries;

        Map add(double x, double y, double z, double x1, double y1, double z1) {
            solids.add(new AABB(x, y, z, x1, y1, z1));
            return this;
        }

        public boolean available(AABB box) {
            return box.minX >= bounds.minX && box.minZ >= bounds.minZ
                    && box.maxX <= bounds.maxX && box.maxZ <= bounds.maxZ;
        }

        public Iterable<VoxelShape> collisions(AABB box) {
            if (!available(box)) throw new AssertionError("access outside loaded area");
            queries++;
            return solids.stream().filter(box::intersects).map(Shapes::create).toList();
        }

        public boolean visible(Vec3 from, Vec3 target) {
            return solids.stream().noneMatch(box -> !box.contains(target) && box.clip(from, target).isPresent());
        }

        WalkPath actor() { return new WalkPath(this, 0.6, 1.8, 1.62); }
    }

    private static Map flat() { return new Map().add(-100, -1, -100, 100, 0, 100); }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void blocked(Runnable test) {
        try {
            test.run();
            throw new AssertionError("unreachable destination accepted");
        } catch (IllegalArgumentException expected) { }
    }

    public static void main(String[] args) {
        Vec3 goal = new Vec3(5.2, 0, 0.7);
        Map detour = flat().add(2, 0, 0, 3, 3, 1);
        var path = detour.actor().search(START, goal, false);
        check(path.get(path.size() - 1).equals(goal), "lost exact destination");
        check(path.stream().anyMatch(p -> Math.abs(p.z - 0.5) >= 1), "did not avoid wall");
        check(detour.actor().search(START, START, false).isEmpty(), "already at goal");

        // One block wide, two blocks high. A wide or tall actor has no alternative passage.
        Map tunnel = flat().add(2, 0, -3, 3, 4, 0).add(2, 0, 1, 3, 4, 4).add(2, 2, 0, 3, 4, 1);
        tunnel.actor().search(START, goal, false);
        blocked(() -> new WalkPath(tunnel, 1.2, 1.8, 1.6).search(START, goal, false));
        blocked(() -> new WalkPath(tunnel, 0.6, 2.2, 2).search(START, goal, false));

        Map steps = flat().add(1, 0, -3, 2, 0.5, 4).add(2, 0, -3, 3, 1, 4);
        var stairs = steps.actor().search(START, new Vec3(3.5, 0, 0.5), false);
        check(stairs.contains(new Vec3(0.5, 0.5, 0.5)), "clipped into slab");
        check(stairs.contains(new Vec3(3.5, 1, 0.5)), "descended inside step");
        steps.add(0, 2, -3, 1, 3, 4);
        blocked(() -> steps.actor().search(START, goal, false));

        Vec3 machine = new Vec3(3.5, 0.5, 0.5);
        Map station = flat().add(3, 0, 0, 4, 1, 1).add(2, 0, 0, 3, 3, 1);
        var work = station.actor().search(START, machine, true);
        Vec3 feet = work.get(work.size() - 1);
        check(feet.distanceTo(machine) <= 2.2 && station.visible(feet.add(0, 1.62, 0), machine),
                "selected an obstructed or distant workstation");
        check(station.actor().search(feet, machine, true).isEmpty(), "already at workstation");

        var gap = new Map().add(-4, -1, -3, 1, 0, 4).add(2, -1, -3, 10, 0, 4);
        blocked(() -> gap.actor().search(START, goal, false));
        blocked(() -> gap.actor().search(START, new Vec3(11, 0, 0), false));
        blocked(() -> gap.actor().search(START, new Vec3(Double.NaN, 0, 0), false));

        Map partition = flat().add(2, 0, -100, 3, 3, 100);
        partition.bounds = new AABB(-100, -4, -100, 100, 6, 100);
        blocked(() -> partition.actor().search(START, goal, false));
        check(partition.queries < 20000, "unbounded collision search");
        System.out.println("WalkPath: detours, body size, steps, visibility, loaded terrain and budget passed");
    }
}
