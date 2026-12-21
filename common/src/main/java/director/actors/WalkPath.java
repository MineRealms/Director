package director.actors;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Bounded walking search on the server thread. Waypoints exclude the actor's current position. */
public final class WalkPath {
    private static final int BUDGET = 1536;
    private static final double EPS = 1e-6;
    private static final int[][] STEPS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private final Terrain terrain;
    private final double radius, height, eye;

    public static List<Vec3> plan(ServerLevel level, LivingEntity actor, Vec3 target, boolean near) {
        return new WalkPath(new World(level, actor), actor.getBbWidth(), actor.getBbHeight(), actor.getEyeHeight())
                .search(actor.position(), target, near);
    }

    interface Terrain {
        boolean available(AABB box);
        Iterable<VoxelShape> collisions(AABB box);
        boolean visible(Vec3 from, Vec3 target);
    }

    private record World(ServerLevel level, LivingEntity actor) implements Terrain {
        public boolean available(AABB box) {
            var border = level.getWorldBorder();
            if (box.minY < level.getMinBuildHeight() || box.maxY > level.getMaxBuildHeight()
                    || !border.isWithinBounds(box.minX, box.minZ) || !border.isWithinBounds(box.maxX, box.maxZ))
                return false;
            // BlockCollisions examines an extra block around the queried volume.
            for (int x = Mth.floor(box.minX - 1 - EPS) >> 4; x <= Mth.floor(box.maxX + 1 + EPS) >> 4; x++)
                for (int z = Mth.floor(box.minZ - 1 - EPS) >> 4; z <= Mth.floor(box.maxZ + 1 + EPS) >> 4; z++)
                    if (level.getChunkSource().getChunkNow(x, z) == null) return false;
            return true;
        }

        public Iterable<VoxelShape> collisions(AABB box) {
            return level.getBlockCollisions(actor, box);
        }

        public boolean visible(Vec3 from, Vec3 target) {
            if (!available(new AABB(from, target))) return false;
            var hit = level.clip(new ClipContext(from, target, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, actor));
            return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(BlockPos.containing(target));
        }
    }

    WalkPath(Terrain terrain, double width, double height, double eye) {
        this.terrain = terrain;
        this.radius = width / 2;
        this.height = height;
        this.eye = eye;
    }

    private record Node(Vec3 feet, Node parent, double cost, double score) {}

    List<Vec3> search(Vec3 start, Vec3 target, boolean near) {
        if (!(start.distanceToSqr(target) <= 96 * 96) || !clear(body(start)))
            throw new IllegalArgumentException("Invalid walk start or destination beyond 96 blocks");
        Vec3 goal = near ? Vec3.atCenterOf(BlockPos.containing(target)) : floor(target.x, target.y, target.z, 0.5);
        if (goal == null || !terrain.available(new AABB(goal, goal)) || (!near && !clear(body(goal))))
            throw new IllegalArgumentException("Walk destination is obstructed, unsupported or unloaded");

        var queue = new PriorityQueue<>(Comparator.comparingDouble(Node::score)
                .thenComparing(Comparator.comparingDouble(Node::cost).reversed()));
        var best = new HashMap<Vec3, Double>();
        queue.add(new Node(start, null, 0, 0));
        best.put(start, 0.0);
        for (int remaining = BUDGET; remaining > 0 && !queue.isEmpty(); remaining--) {
            Node n = queue.remove();
            Vec3 p = n.feet;
            if (n.cost > best.get(p)) continue;
            double horizontal = Math.hypot(p.x - goal.x, p.z - goal.z);
            if (near) {
                Vec3 eyes = p.add(0, eye, 0);
                if (horizontal >= 0.9 && horizontal <= 2.1 && eyes.distanceToSqr(goal) <= 3.5 * 3.5
                        && (n.parent != null || floor(p.x, p.y, p.z, EPS) != null)
                        && terrain.visible(eyes, goal)) return route(n);
            } else if (horizontal <= 1 + EPS && Math.abs(p.y - goal.y) <= 1 + EPS && passable(p, goal)) {
                return route(p.equals(goal) ? n : new Node(goal, n, 0, 0));
            }

            double x = Math.floor(p.x) + 0.5, z = Math.floor(p.z) + 0.5;
            // A non-centered spawn may need to align before turning into a narrow passage.
            for (int i = n.parent == null ? -1 : 0; i < STEPS.length; i++) {
                double nx = i < 0 ? x : x + STEPS[i][0], nz = i < 0 ? z : z + STEPS[i][1];
                if (near && nx == goal.x && nz == goal.z) continue;
                Vec3 next = floor(nx, p.y, nz, 1);
                if (next == null) continue;
                double cost = n.cost + Math.hypot(nx - p.x, nz - p.z) + Math.abs(next.y - p.y);
                if (cost >= best.getOrDefault(next, Double.POSITIVE_INFINITY) || !passable(p, next)) continue;
                best.put(next, cost);
                double estimate = Math.abs(nx - goal.x) + Math.abs(nz - goal.z) + Math.abs(next.y - goal.y);
                queue.add(new Node(next, n, cost, cost + estimate));
            }
        }
        throw new IllegalArgumentException("No walkable route in loaded terrain within the search budget");
    }

    // Use individual collision boxes so a stair's lower tread is not treated as its upper tread.
    private Vec3 floor(double x, double y, double z, double reach) {
        var probe = new AABB(x - EPS, y - reach - EPS, z - EPS, x + EPS, y + reach + EPS, z + EPS);
        if (!terrain.available(probe)) return null;
        double top = Double.NEGATIVE_INFINITY;
        for (var shape : terrain.collisions(probe)) {
            for (var part : shape.toAabbs()) {
                if (part.intersects(probe) && part.maxY <= probe.maxY) top = Math.max(top, part.maxY);
            }
        }
        return Double.isFinite(top) ? new Vec3(x, top, z) : null;
    }

    private AABB body(Vec3 p) {
        return new AABB(p.x - radius, p.y, p.z - radius, p.x + radius, p.y + height, p.z + radius).deflate(EPS);
    }

    private boolean clear(AABB box) {
        return terrain.available(box) && !terrain.collisions(box).iterator().hasNext();
    }

    private static Vec3 bend(Vec3 from, Vec3 to) {
        return from.y < to.y ? new Vec3(from.x, to.y, from.z) : new Vec3(to.x, from.y, to.z);
    }

    private boolean passable(Vec3 from, Vec3 to) {
        AABB a = body(from), b = body(to);
        if (from.y == to.y) return clear(a.minmax(b));
        AABB mid = body(bend(from, to));
        return clear(a.minmax(mid)) && clear(mid.minmax(b));
    }

    private static List<Vec3> route(Node node) {
        var path = new ArrayList<Vec3>();
        for (Node n = node; n.parent != null; n = n.parent) {
            path.add(n.feet);
            Vec3 p = n.parent.feet;
            if (p.y != n.feet.y && (p.x != n.feet.x || p.z != n.feet.z)) path.add(bend(p, n.feet));
        }
        Collections.reverse(path);
        return path;
    }
}
