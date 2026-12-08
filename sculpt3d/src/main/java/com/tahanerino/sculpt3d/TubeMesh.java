package com.tahanerino.sculpt3d;

import javafx.scene.shape.TriangleMesh;

import java.util.List;

public final class TubeMesh {

    private static final int SIDES = 4;

    private TubeMesh() {}

    public static TriangleMesh build(List<Vec3[]> segments, double radius) {
        TriangleMesh mesh = new TriangleMesh();
        mesh.getTexCoords().addAll(0, 0);
        float[] points = new float[segments.size() * SIDES * 2 * 3];
        int[] faces = new int[segments.size() * SIDES * 2 * 6];
        int pi = 0, fi = 0;
        for (int s = 0; s < segments.size(); s++) {
            Vec3 a = segments.get(s)[0], b = segments.get(s)[1];
            Vec3 d = b.sub(a);
            if (d.length() < 1e-9) d = new Vec3(0, 1, 0);
            d = d.normalized();
            Vec3 helper = Math.abs(d.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
            Vec3 e1 = d.cross(helper).normalized();
            Vec3 e2 = d.cross(e1).normalized();
            int base = s * SIDES * 2;
            for (int end = 0; end < 2; end++) {
                Vec3 c = end == 0 ? a : b;
                for (int k = 0; k < SIDES; k++) {
                    double t = 2 * Math.PI * k / SIDES;
                    Vec3 o = e1.scale(Math.cos(t) * radius).add(e2.scale(Math.sin(t) * radius));
                    points[pi++] = (float) (c.x + o.x);
                    points[pi++] = (float) (c.y + o.y);
                    points[pi++] = (float) (c.z + o.z);
                }
            }
            for (int k = 0; k < SIDES; k++) {
                int a0 = base + k, a1 = base + (k + 1) % SIDES;
                int b0 = base + SIDES + k, b1 = base + SIDES + (k + 1) % SIDES;
                int[] tri = {a0, 0, a1, 0, b1, 0, a0, 0, b1, 0, b0, 0};
                System.arraycopy(tri, 0, faces, fi, 12);
                fi += 12;
            }
        }
        mesh.getPoints().setAll(points);
        mesh.getFaces().setAll(faces);
        return mesh;
    }
}
