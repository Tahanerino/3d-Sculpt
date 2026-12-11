package com.tahanerino.sculpt3d;

import javafx.scene.Group;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.Sphere;

import java.util.ArrayList;
import java.util.List;

public class PolygonTool {

    public enum SnapKind { VERTEX, EDGE, MIDPOINT, SURFACE, AXIS, GRID, PLANE, CLOSE }

    public enum DrawPlane { XZ, XY, YZ }

    public static class Snap {
        public final SnapKind kind;
        public final Vec3 world;
        public final PolyModel model;
        public final int vertex;
        public final int edgeA;
        public final int edgeB;
        public final int face;
        public int axis = -1;

        Snap(SnapKind kind, Vec3 world, PolyModel model, int vertex, int edgeA, int edgeB, int face) {
            this.kind = kind;
            this.world = world;
            this.model = model;
            this.vertex = vertex;
            this.edgeA = edgeA;
            this.edgeB = edgeB;
            this.face = face;
        }

        Snap at(Vec3 moved) {
            Snap s = new Snap(kind, moved, model, vertex, edgeA, edgeB, face);
            s.axis = axis;
            return s;
        }
    }

    private static final double VERTEX_SNAP_PX = 10;
    private static final double EDGE_SNAP_PX = 7;
    private static final double MIDPOINT_SNAP_PX = 9;
    private static final double AXIS_SNAP_PX = 12;
    private static final Vec3[] AXES = {new Vec3(1, 0, 0), new Vec3(0, 1, 0), new Vec3(0, 0, 1)};
    private static final String[] AXIS_NAMES = {"X", "Y (up)", "Z"};

    private static final PhongMaterial START = new PhongMaterial(Color.web("#4cd964"));
    private static final PhongMaterial START_READY = new PhongMaterial(Color.web("#b6ffbf"));
    private static final PhongMaterial PLACED = new PhongMaterial(Color.web("#ff9f1c"));
    private static final PhongMaterial CURRENT = new PhongMaterial(Color.web("#ffe066"));
    private static final PhongMaterial EDGE_DRAWN = new PhongMaterial(Color.web("#ff9f1c"));
    private static final PhongMaterial EDGE_RUBBER = new PhongMaterial(Color.web("#ffd8a8"));
    private static final PhongMaterial EDGE_CLOSING = new PhongMaterial(Color.web("#6b7280"));
    private static final PhongMaterial EDGE_TARGET = new PhongMaterial(Color.web("#3fd0ff"));
    private static final PhongMaterial HOVER_VERTEX = new PhongMaterial(Color.web("#4cd964"));
    private static final PhongMaterial HOVER_EDGE = new PhongMaterial(Color.web("#3fd0ff"));
    private static final PhongMaterial HOVER_SURFACE = new PhongMaterial(Color.web("#5b8cff"));
    private static final PhongMaterial HOVER_PLANE = new PhongMaterial(Color.web("#f5f5f5"));
    private static final PhongMaterial HOVER_MIDPOINT = new PhongMaterial(Color.web("#ff5ec4"));
    private static final PhongMaterial[] AXIS_MATERIALS = {
            new PhongMaterial(Color.web("#ff4d4d")), new PhongMaterial(Color.web("#4cd964")), new PhongMaterial(Color.web("#4d8dff"))};
    private static final PhongMaterial FACE_PLANE = new PhongMaterial(Color.web("#8a5ab8"));

    private final List<Snap> placed = new ArrayList<>();
    private final Group preview = new Group();
    private Snap hover;
    private Vec3 anchor;
    private Vec3[] hostBasis;
    private Vec3 hostOrigin;
    private ViewProjector projector;
    private String lastError = "";
    private DrawPlane drawPlane = DrawPlane.XZ;
    private boolean followFaces = true;
    private double gridStep = 0;

    public PolygonTool() {
        preview.setMouseTransparent(true);
    }

    public void setProjector(ViewProjector projector) { this.projector = projector; }
    public Group getPreviewGroup() { return preview; }
    public boolean hasPoints() { return !placed.isEmpty(); }
    public int pointCount() { return placed.size(); }
    public boolean canClose() { return placed.size() >= 3; }
    public Snap getHover() { return hover; }
    public String getLastError() { return lastError; }
    public boolean onFace() { return hostBasis != null; }
    public DrawPlane getDrawPlane() { return drawPlane; }
    public boolean isFollowFaces() { return followFaces; }
    public void setFollowFaces(boolean follow) { followFaces = follow; }
    public void setGridStep(double step) { gridStep = step; }
    public Snap lastPlaced() { return placed.isEmpty() ? null : placed.get(placed.size() - 1); }
    public static String axisName(int axis) { return axis >= 0 ? AXIS_NAMES[axis] : ""; }

    public PolyModel firstSnappedModel() {
        for (Snap s : placed) if (s.model != null) return s.model;
        return null;
    }

    public void setDrawPlane(DrawPlane plane) {
        drawPlane = plane;
        hostBasis = null;
        hostOrigin = null;
        if (!placed.isEmpty()) anchor = lastPlaced().world;
        refreshPreview();
    }

    public static Vec3[] axisBasis(DrawPlane plane) {
        return switch (plane) {
            case XY -> new Vec3[]{new Vec3(0, 0, 1), new Vec3(1, 0, 0), new Vec3(0, -1, 0)};
            case YZ -> new Vec3[]{new Vec3(1, 0, 0), new Vec3(0, 0, 1), new Vec3(0, -1, 0)};
            default -> new Vec3[]{new Vec3(0, -1, 0), new Vec3(1, 0, 0), new Vec3(0, 0, 1)};
        };
    }

    public Vec3[] basis() {
        return hostBasis != null ? hostBasis : axisBasis(drawPlane);
    }

    public Vec3[] workPlane() {
        if (hostBasis != null) return new Vec3[]{hostOrigin, hostBasis[0]};
        if (anchor == null) return new Vec3[]{new Vec3(0, 0, 0), new Vec3(0, 1, 0)};
        return new Vec3[]{anchor, axisBasis(drawPlane)[0]};
    }

    private static Vec3[] faceBasis(PolyModel m, int face) {
        PolyModel.Face f = m.faces.get(face);
        Vec3 n = m.toWorld(m.faceNormal(face)).sub(m.toWorld(new Vec3())).normalized();
        Vec3 e = m.toWorld(m.vertices.get(f.outer[1])).sub(m.toWorld(m.vertices.get(f.outer[0])));
        Vec3 u = e.sub(n.scale(e.dot(n))).normalized();
        return new Vec3[]{n, u, n.cross(u)};
    }

    public Vec3[] planeFor(Snap start) {
        Vec3[] b = followFaces && start.kind == SnapKind.SURFACE && start.model != null && start.face >= 0
                ? faceBasis(start.model, start.face) : axisBasis(drawPlane);
        return new Vec3[]{start.world, b[0], b[1], b[2]};
    }

    public double currentLength() {
        Snap last = lastPlaced();
        return last == null || hover == null ? -1 : last.world.distance(hover.world);
    }

    public double currentAngle() {
        Snap last = lastPlaced();
        if (last == null || hover == null) return Double.NaN;
        Vec3[] b = basis();
        Vec3 d = hover.world.sub(last.world);
        return Math.toDegrees(Math.atan2(d.dot(b[2]), d.dot(b[1])));
    }

    public Snap pointAtDistance(double length, Double angleDegrees) {
        Snap last = lastPlaced();
        if (last == null) return null;
        Vec3 dir;
        if (angleDegrees != null) {
            Vec3[] b = basis();
            double a = Math.toRadians(angleDegrees);
            dir = b[1].scale(Math.cos(a)).add(b[2].scale(Math.sin(a)));
        } else {
            if (hover == null) return null;
            dir = hover.world.sub(last.world);
            if (dir.length() < 1e-9) return null;
        }
        Snap s = new Snap(angleDegrees == null && hover.kind == SnapKind.AXIS ? SnapKind.AXIS : SnapKind.PLANE,
                last.world.add(dir.normalized().scale(length)), null, -1, -1, -1, -1);
        if (angleDegrees == null) s.axis = hover.axis;
        return s;
    }

    public static Snap freeSnap(Vec3 world, PolyModel model, int face) {
        return new Snap(model != null ? SnapKind.SURFACE : SnapKind.PLANE, world, model, -1, -1, -1, face);
    }

    public void placeAll(List<Snap> snaps) {
        placed.clear();
        anchor = null;
        hostBasis = null;
        hostOrigin = null;
        for (Snap s : snaps) place(s, false);
    }

    public Snap resolve(double sx, double sy, Vec3 surfaceHit, PolyModel surfaceModel, int surfaceFace,
                        boolean exact3d, List<PolyModel> models) {
        if (projector == null) return null;
        if (placed.size() >= 3) {
            double[] s = projector.project(placed.get(0).world);
            if (s != null && Math.hypot(s[0] - sx, s[1] - sy) <= VERTEX_SNAP_PX) {
                return new Snap(SnapKind.CLOSE, placed.get(0).world, placed.get(0).model, placed.get(0).vertex, -1, -1, -1);
            }
        }
        return onPlane(rawSnap(sx, sy, surfaceHit, surfaceModel, surfaceFace, models), exact3d);
    }

    private Snap rawSnap(double sx, double sy, Vec3 surfaceHit, PolyModel surfaceModel, int surfaceFace, List<PolyModel> models) {
        Snap best = null;
        double bestPx = VERTEX_SNAP_PX;
        for (PolyModel m : models) {
            for (int i = 0; i < m.vertices.size(); i++) {
                Vec3 w = m.toWorld(m.vertices.get(i));
                double[] s = projector.project(w);
                if (s == null) continue;
                double d = Math.hypot(s[0] - sx, s[1] - sy);
                if (d <= bestPx) {
                    bestPx = d;
                    best = new Snap(SnapKind.VERTEX, w, m, i, -1, -1, -1);
                }
            }
        }
        if (best != null) return best;

        Vec3[] ray = projector.ray(sx, sy);
        bestPx = EDGE_SNAP_PX;
        for (PolyModel m : models) {
            for (int[] e : m.edges()) {
                Vec3 a = m.toWorld(m.vertices.get(e[0]));
                Vec3 b = m.toWorld(m.vertices.get(e[1]));
                Vec3 mid = a.add(b).scale(0.5);
                double[] ms = projector.project(mid);
                if (ms != null && Math.hypot(ms[0] - sx, ms[1] - sy) <= MIDPOINT_SNAP_PX) {
                    best = new Snap(SnapKind.MIDPOINT, mid, m, -1, e[0], e[1], -1);
                    bestPx = 0;
                    continue;
                }
                Vec3 q = closestOnSegmentToRay(a, b, ray[0], ray[1]);
                double[] s = projector.project(q);
                if (s == null) continue;
                double d = Math.hypot(s[0] - sx, s[1] - sy);
                if (d <= bestPx) {
                    bestPx = d;
                    best = new Snap(SnapKind.EDGE, q, m, -1, e[0], e[1], -1);
                }
            }
        }
        if (best != null) return best;

        if (surfaceHit != null) return new Snap(SnapKind.SURFACE, surfaceHit, surfaceModel, -1, -1, -1, surfaceFace);

        Vec3[] plane = workPlane();
        Vec3 hit = intersectPlane(ray[0], ray[1], plane[0], plane[1]);
        if (hit == null) return null;
        Vec3 n = plane[1].normalized();
        if (gridStep > 0) {
            Vec3 snapped = new Vec3(
                    Math.abs(n.x) > 0.999 ? hit.x : Math.round(hit.x / gridStep) * gridStep,
                    Math.abs(n.y) > 0.999 ? hit.y : Math.round(hit.y / gridStep) * gridStep,
                    Math.abs(n.z) > 0.999 ? hit.z : Math.round(hit.z / gridStep) * gridStep);
            if (Math.abs(snapped.sub(plane[0]).dot(n)) < 1e-9) return new Snap(SnapKind.GRID, snapped, null, -1, -1, -1, -1);
        }
        Snap last = lastPlaced();
        if (last != null) {
            Snap bestAxis = null;
            double bestAxisPx = AXIS_SNAP_PX;
            for (int k = 0; k < 3; k++) {
                if (Math.abs(AXES[k].dot(n)) > 1e-6) continue;
                Vec3 q = last.world.add(AXES[k].scale(hit.sub(last.world).dot(AXES[k])));
                double[] s = projector.project(q);
                if (s == null) continue;
                double d = Math.hypot(s[0] - sx, s[1] - sy);
                if (d <= bestAxisPx && q.distance(last.world) > 1e-6) {
                    bestAxisPx = d;
                    bestAxis = new Snap(SnapKind.AXIS, q, null, -1, -1, -1, -1);
                    bestAxis.axis = k;
                }
            }
            if (bestAxis != null) return bestAxis;
        }
        return new Snap(SnapKind.PLANE, hit, null, -1, -1, -1, -1);
    }

    // Keep a snap that already lies on the plane; otherwise drop it onto the plane as a free point
    private Snap onPlane(Snap snap, boolean exact3d) {
        if (snap == null || placed.isEmpty() || snap.kind == SnapKind.CLOSE) return snap;
        Vec3[] plane = workPlane();
        Vec3 n = plane[1].normalized();
        double d = snap.world.sub(plane[0]).dot(n);
        if (Math.abs(d) < 1e-7) return snap;
        boolean structural = snap.kind == SnapKind.VERTEX || snap.kind == SnapKind.EDGE || snap.kind == SnapKind.MIDPOINT;
        if (exact3d && structural) return snap;
        Vec3 projected = snap.world.sub(n.scale(d));
        if (structural) return new Snap(SnapKind.PLANE, projected, snap.model, -1, -1, -1, -1);
        return snap.at(projected);
    }

    static Vec3 intersectPlane(Vec3 origin, Vec3 dir, Vec3 point, Vec3 normal) {
        double denom = dir.dot(normal);
        if (Math.abs(denom) < 1e-9) return null;
        double t = point.sub(origin).dot(normal) / denom;
        if (t <= 0) return null;
        return origin.add(dir.scale(t));
    }

    static Vec3 closestOnSegmentToRay(Vec3 a, Vec3 b, Vec3 o, Vec3 d) {
        Vec3 u = b.sub(a);
        Vec3 w = a.sub(o);
        double uu = u.dot(u), ud = u.dot(d), dd = d.dot(d), uw = u.dot(w), dw = d.dot(w);
        double denom = uu * dd - ud * ud;
        double s = denom < 1e-12 ? 0 : (ud * dw - dd * uw) / denom;
        if (uu > 1e-12) s = Math.max(0, Math.min(1, s));
        return a.add(u.scale(s));
    }

    public void setHover(Snap snap) {
        hover = snap;
        refreshPreview();
    }

    public boolean place(Snap snap) {
        return place(snap, false);
    }

    public boolean place(Snap snap, boolean exact3d) {
        if (snap == null) return false;
        if (snap.kind == SnapKind.CLOSE) return true;
        if (placed.isEmpty()) {
            anchor = snap.world;
            if (followFaces && snap.kind == SnapKind.SURFACE && snap.model != null && snap.face >= 0) {
                hostBasis = faceBasis(snap.model, snap.face);
                PolyModel m = snap.model;
                hostOrigin = m.toWorld(m.vertices.get(m.faces.get(snap.face).outer[0]));
                Vec3 n = hostBasis[0];
                snap = snap.at(snap.world.sub(n.scale(snap.world.sub(hostOrigin).dot(n))));
                anchor = snap.world;
            }
        } else {
            snap = onPlane(snap, exact3d);
        }
        for (Snap s : placed) {
            if (s.world.distance(snap.world) < 1e-6) return false;
        }
        placed.add(snap);
        refreshPreview();
        return false;
    }

    public void removeLast() {
        if (!placed.isEmpty()) placed.remove(placed.size() - 1);
        if (placed.isEmpty()) {
            anchor = null;
            hostBasis = null;
            hostOrigin = null;
        }
        refreshPreview();
    }

    public void cancel() {
        placed.clear();
        anchor = null;
        hostBasis = null;
        hostOrigin = null;
        refreshPreview();
    }

    public boolean commit(PolyModel target, Vec3 cameraPosition) {
        lastError = "";
        if (placed.size() < 3) {
            lastError = "A face needs at least 3 vertices";
            return false;
        }
        Object[] before = target.snapshot();
        List<Integer> loop = new ArrayList<>();
        for (Snap s : placed) {
            Vec3 local = target.toLocal(s.world);
            int idx;
            if (s.model == target && s.kind == SnapKind.VERTEX) idx = s.vertex;
            else if (s.model == target && (s.kind == SnapKind.EDGE || s.kind == SnapKind.MIDPOINT)) idx = target.insertOnEdge(s.edgeA, s.edgeB, local);
            else idx = target.addVertex(local);
            if (loop.isEmpty() || loop.get(loop.size() - 1) != idx) loop.add(idx);
        }
        if (loop.size() > 1 && loop.get(0).equals(loop.get(loop.size() - 1))) loop.remove(loop.size() - 1);

        int[] ids = loop.stream().mapToInt(Integer::intValue).toArray();
        List<Vec3> pts = new ArrayList<>();
        for (int i : ids) pts.add(target.vertices.get(i));
        if (ids.length < 3 || loop.stream().distinct().count() != ids.length || PolyModel.triangulate(pts) == null) {
            target.restore(before);
            lastError = "That outline crosses itself or has no area";
            return false;
        }
        if (!PolyModel.isFlat(pts)) {
            target.restore(before);
            lastError = "Those vertices are not on one flat plane, so no face was made";
            return false;
        }

        int host = target.findHostFace(ids);
        if (host >= 0) {
            String error = target.splitFace(host, ids);
            if (error != null) {
                target.restore(before);
                lastError = error;
                return false;
            }
        } else {
            if (target.overlapsCoplanarFace(ids)) {
                target.restore(before);
                lastError = "That face would overlap an existing face: start the outline on that face to cut it";
                return false;
            }
            if (needsReversal(target, ids, pts, cameraPosition)) ids = PolyModel.reversed(ids);
            target.addPolygon(ids);
        }
        target.rebuild();
        cancel();
        return true;
    }

    private static boolean needsReversal(PolyModel target, int[] ids, List<Vec3> pts, Vec3 cameraPosition) {
        int m = ids.length;
        for (int i = 0; i < m; i++) {
            int a = ids[i], b = ids[(i + 1) % m];
            if (target.hasDirectedEdge(a, b)) return true;
            if (target.hasDirectedEdge(b, a)) return false;
        }
        Vec3 centroid = new Vec3();
        for (Vec3 p : pts) centroid.addInPlace(p);
        centroid = target.toWorld(centroid.scale(1.0 / m));
        Vec3 n = PolyModel.newellNormal(pts);
        Vec3 worldN = target.toWorld(n).sub(target.toWorld(new Vec3()));
        return worldN.dot(cameraPosition.sub(centroid)) < 0;
    }

    private void refreshPreview() {
        preview.getChildren().clear();
        if (projector == null) return;
        Vec3 cam = projector.cameraPosition();
        boolean ready = hover != null && hover.kind == SnapKind.CLOSE;

        List<Vec3[]> drawn = new ArrayList<>();
        for (int i = 0; i + 1 < placed.size(); i++) drawn.add(new Vec3[]{placed.get(i).world, placed.get(i + 1).world});
        Vec3 focus = placed.isEmpty() ? (hover == null ? null : hover.world) : placed.get(placed.size() - 1).world;
        double scale = focus == null ? 0.01 : 0.006 * Math.max(1, focus.distance(cam));
        addTubes(drawn, scale * 0.45, EDGE_DRAWN);

        addPlaneGrid(scale);
        if (hover != null && hover.model != null && (hover.kind == SnapKind.EDGE || hover.kind == SnapKind.MIDPOINT)) {
            List<Vec3[]> target = new ArrayList<>();
            target.add(new Vec3[]{hover.model.toWorld(hover.model.vertices.get(hover.edgeA)),
                    hover.model.toWorld(hover.model.vertices.get(hover.edgeB))});
            addTubes(target, scale * 0.55, EDGE_TARGET);
        }
        if (hover != null && !placed.isEmpty()) {
            List<Vec3[]> rubber = new ArrayList<>();
            rubber.add(new Vec3[]{placed.get(placed.size() - 1).world, hover.world});
            addTubes(rubber, scale * 0.3, hover.axis >= 0 ? AXIS_MATERIALS[hover.axis] : EDGE_RUBBER);
            if (placed.size() >= 2 && !ready) {
                List<Vec3[]> closing = new ArrayList<>();
                closing.add(new Vec3[]{hover.world, placed.get(0).world});
                addTubes(closing, scale * 0.2, EDGE_CLOSING);
            }
        }

        for (int i = 0; i < placed.size(); i++) {
            PhongMaterial mat;
            double r = scale;
            if (i == 0) {
                mat = ready ? START_READY : START;
                r = ready ? scale * 2.2 : scale * 1.4;
            } else if (i == placed.size() - 1) {
                mat = CURRENT;
                r = scale * 1.3;
            } else {
                mat = PLACED;
            }
            addSphere(placed.get(i).world, r, mat);
        }

        if (hover != null && !ready) {
            PhongMaterial mat = switch (hover.kind) {
                case VERTEX -> HOVER_VERTEX;
                case EDGE -> HOVER_EDGE;
                case MIDPOINT -> HOVER_MIDPOINT;
                case SURFACE -> HOVER_SURFACE;
                case AXIS -> AXIS_MATERIALS[hover.axis];
                default -> HOVER_PLANE;
            };
            addSphere(hover.world, scale * (hover.kind == SnapKind.VERTEX ? 1.5 : 1.0), mat);
        }
    }

    public static PhongMaterial planeMaterial(DrawPlane plane) {
        return switch (plane) {
            case XY -> AXIS_MATERIALS[2];
            case YZ -> AXIS_MATERIALS[0];
            default -> AXIS_MATERIALS[1];
        };
    }

    private void addPlaneGrid(double scale) {
        Vec3 centre = placed.isEmpty() ? (hover == null ? null : hover.world) : anchor;
        if (centre == null) return;
        boolean hoverFace = placed.isEmpty() && hover != null && followFaces
                && hover.kind == SnapKind.SURFACE && hover.model != null && hover.face >= 0;
        boolean facePlane = hostBasis != null || hoverFace;
        Vec3[] b = hostBasis != null ? hostBasis : hoverFace ? faceBasis(hover.model, hover.face) : axisBasis(drawPlane);
        double step = gridStep > 0 ? Math.max(gridStep, 0.25) : 0.5;
        int half = 6;
        List<Vec3[]> lines = new ArrayList<>();
        for (int i = -half; i <= half; i++) {
            lines.add(new Vec3[]{centre.add(b[1].scale(i * step)).add(b[2].scale(-half * step)), centre.add(b[1].scale(i * step)).add(b[2].scale(half * step))});
            lines.add(new Vec3[]{centre.add(b[2].scale(i * step)).add(b[1].scale(-half * step)), centre.add(b[2].scale(i * step)).add(b[1].scale(half * step))});
        }
        addTubes(lines, scale * 0.12, facePlane ? FACE_PLANE : planeMaterial(drawPlane));
    }

    private void addSphere(Vec3 p, double r, PhongMaterial mat) {
        Sphere s = new Sphere(r, 12);
        s.setMaterial(mat);
        s.setTranslateX(p.x);
        s.setTranslateY(p.y);
        s.setTranslateZ(p.z);
        preview.getChildren().add(s);
    }

    private void addTubes(List<Vec3[]> segments, double radius, PhongMaterial mat) {
        if (segments.isEmpty()) return;
        MeshView v = new MeshView(TubeMesh.build(segments, radius));
        v.setMaterial(mat);
        v.setCullFace(CullFace.NONE);
        preview.getChildren().add(v);
    }
}
