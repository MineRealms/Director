package director.replay;

import java.util.UUID;

/** Only the interpolation endpoints survive replacement by a full snapshot. */
record ReplayMotion<T>(int id, UUID uuid, T type, int age,
                       double x, double y, double z, float yaw, float pitch, float head, float body) {
    boolean continues(int nextId, UUID nextUuid, T nextType, int nextAge) {
        return id==nextId && uuid.equals(nextUuid) && type==nextType && age<=nextAge;
    }

    static int seekBase(Tape.Reader tape,int goal) {
        // The renderer samples [goal - 1, goal]. At a checkpoint the preceding pose
        // is on the other side of the snapshot. The final frame always renders at 1.
        return tape.base(goal>0 && goal<tape.count()-1 ? goal-1 : goal);
    }
}
