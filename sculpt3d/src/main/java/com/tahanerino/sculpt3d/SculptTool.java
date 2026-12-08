package com.tahanerino.sculpt3d;

import java.util.List;

public class SculptTool {

    public enum Mode { PUSH, PULL, SMOOTH }

    private static final int MAX_DABS_PER_STROKE = 200;

    public double radius = 1.2;
    public double strength = 0.35;
    public double shapePreservation = 0.35;
    public Mode mode = Mode.PULL;

    private int[] candidates = new int[0];
    private int[] affected = new int[0];
    private double[] weights = new double[0];
    private double[] newPositions = new double[0];
    private final double[] normal = new double[3];

    public void apply(EditableMesh mesh, Vec3 center) {
        applyStroke(mesh, center, center);
    }

    public void applyStroke(EditableMesh mesh, Vec3 from, Vec3 to) {
        double dist = from.distance(to);
        double step = Math.max(radius * 0.35, 0.02);
        int steps = Math.min(MAX_DABS_PER_STROKE, Math.max(1, (int) Math.ceil(dist / step)));

        int candidateCount = gatherCandidates(mesh, from, to);
        if (candidateCount == 0) return;

        for (int s = 1; s <= steps; s++) {
            double t = (double) s / steps;
            double cx = from.x + (to.x - from.x) * t;
            double cy = from.y + (to.y - from.y) * t;
            double cz = from.z + (to.z - from.z) * t;
            dab(mesh, cx, cy, cz, candidateCount);
        }
    }

    private void ensureCapacity(int n) {
        if (candidates.length < n) {
            candidates = new int[n];
            affected = new int[n];
            weights = new double[n];
            newPositions = new double[n * 3];
        }
    }

    // Keep only vertices within one radius of the stroke segment
    private int gatherCandidates(EditableMesh mesh, Vec3 a, Vec3 b) {
        int n = mesh.vertexCount();
        ensureCapacity(n);
        List<Vec3> pos = mesh.positions;
        double abx = b.x - a.x, aby = b.y - a.y, abz = b.z - a.z;
        double len2 = abx * abx + aby * aby + abz * abz;
        double r2 = radius * radius;
        int count = 0;
        for (int i = 0; i < n; i++) {
            Vec3 p = pos.get(i);
            double apx = p.x - a.x, apy = p.y - a.y, apz = p.z - a.z;
            double t = 0;
            if (len2 > 0) t = Math.max(0, Math.min(1, (apx * abx + apy * aby + apz * abz) / len2));
            double dx = apx - t * abx, dy = apy - t * aby, dz = apz - t * abz;
            if (dx * dx + dy * dy + dz * dz <= r2) candidates[count++] = i;
        }
        return count;
    }

    private void dab(EditableMesh mesh, double cx, double cy, double cz, int candidateCount) {
        List<Vec3> pos = mesh.positions;
        double r2 = radius * radius;

        int count = 0;
        for (int k = 0; k < candidateCount; k++) {
            int i = candidates[k];
            Vec3 p = pos.get(i);
            double dx = p.x - cx, dy = p.y - cy, dz = p.z - cz;
            double d2 = dx * dx + dy * dy + dz * dz;
            if (d2 > r2) continue;
            double t = 1.0 - Math.sqrt(d2) / radius;
            affected[count] = i;
            weights[count] = t * t * t * (t * (t * 6 - 15) + 10);
            count++;
        }
        if (count == 0) return;

        double nx = 0, ny = 0, nz = 0;
        if (mode != Mode.SMOOTH) {
            for (int k = 0; k < count; k++) {
                mesh.vertexNormal(affected[k], normal);
                nx += normal[0];
                ny += normal[1];
                nz += normal[2];
            }
            double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (len < 1e-9) {
                nx = 0; ny = 1; nz = 0;
            } else {
                nx /= len; ny /= len; nz /= len;
            }
        }

        double push = mode == Mode.PUSH ? -strength : strength;
        double relaxFactor = mode == Mode.SMOOTH ? 0.5 : shapePreservation * 0.5;

        for (int k = 0; k < count; k++) {
            int i = affected[k];
            double w = weights[k];
            Vec3 p = pos.get(i);
            double x = p.x, y = p.y, z = p.z;

            if (mode != Mode.SMOOTH) {
                x += nx * push * w;
                y += ny * push * w;
                z += nz * push * w;
            }

            int[] nbrs = mesh.neighborsOf(i);
            if (nbrs.length > 0 && relaxFactor > 0) {
                double ax = 0, ay = 0, az = 0;
                for (int j : nbrs) {
                    Vec3 q = pos.get(j);
                    ax += q.x;
                    ay += q.y;
                    az += q.z;
                }
                ax /= nbrs.length;
                ay /= nbrs.length;
                az /= nbrs.length;
                double relax = w * relaxFactor;
                x += (ax - p.x) * relax;
                y += (ay - p.y) * relax;
                z += (az - p.z) * relax;
            }

            newPositions[k * 3] = x;
            newPositions[k * 3 + 1] = y;
            newPositions[k * 3 + 2] = z;
        }

        // Write after computing every new position, to read neighbours at pre-dab values
        for (int k = 0; k < count; k++) {
            int i = affected[k];
            pos.get(i).set(newPositions[k * 3], newPositions[k * 3 + 1], newPositions[k * 3 + 2]);
            mesh.markMoved(i);
        }
    }
}
