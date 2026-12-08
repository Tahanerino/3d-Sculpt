package com.tahanerino.sculpt3d;

import javafx.scene.Group;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.Sphere;

import java.util.ArrayList;
import java.util.List;

public class ShapeTool {

    public enum Shape { FREEFORM, RECTANGLE, TRIANGLE, CIRCLE, ELLIPSE, POLYGON }

    private static final PhongMaterial OUTLINE = new PhongMaterial(Color.web("#ff9f1c"));
    private static final PhongMaterial ANCHOR = new PhongMaterial(Color.web("#4cd964"));

    public Shape shape = Shape.FREEFORM;
    public int circleSegments = 24;
    public int polygonSides = 6;
    public double gridStep = 0;

    private final Group preview = new Group();
    private PolygonTool.Snap anchor;
    private Vec3[] plane;
    private Vec3 hoverPoint;
    private boolean square;
    private ViewProjector projector;

    public ShapeTool() {
        preview.setMouseTransparent(true);
    }

    public void setProjector(ViewProjector projector) { this.projector = projector; }
    public Group getPreviewGroup() { return preview; }
    public boolean hasAnchor() { return anchor != null; }
    public PolygonTool.Snap getAnchor() { return anchor; }
    public Vec3[] getPlane() { return plane; }

    public void setAnchor(PolygonTool.Snap snap, Vec3[] shapePlane) {
        anchor = snap;
        plane = shapePlane;
        hoverPoint = null;
        refresh();
    }

    public void cancel() {
        anchor = null;
        plane = null;
        hoverPoint = null;
        refresh();
    }

    public void hover(Vec3[] worldRay, boolean keepSquare) {
        if (anchor == null) return;
        square = keepSquare;
        Vec3 hit = PolygonTool.intersectPlane(worldRay[0], worldRay[1], plane[0], plane[1]);
        if (hit == null) hit = PolygonTool.intersectPlane(worldRay[0], worldRay[1].scale(-1), plane[0], plane[1]);
        if (hit == null) return;
        if (gridStep > 0) {
            Vec3 d = hit.sub(plane[0]);
            double a = Math.round(d.dot(plane[2]) / gridStep) * gridStep;
            double b = Math.round(d.dot(plane[3]) / gridStep) * gridStep;
            hit = plane[0].add(plane[2].scale(a)).add(plane[3].scale(b));
        }
        hoverPoint = hit;
        refresh();
    }

    public boolean boxShape() {
        return shape == Shape.RECTANGLE || shape == Shape.TRIANGLE || shape == Shape.ELLIPSE;
    }

    public double[] currentSize() {
        if (anchor == null || hoverPoint == null) return null;
        Vec3 d = hoverPoint.sub(plane[0]);
        if (boxShape()) return new double[]{Math.abs(d.dot(plane[2])), Math.abs(d.dot(plane[3]))};
        return new double[]{d.length()};
    }

    public List<Vec3> outline() {
        if (anchor == null || hoverPoint == null) return null;
        Vec3 d = hoverPoint.sub(plane[0]);
        double a = d.dot(plane[2]), b = d.dot(plane[3]);
        Vec3 u = plane[2], v = plane[3];
        switch (shape) {
            case RECTANGLE -> {
                if (square) {
                    double side = Math.max(Math.abs(a), Math.abs(b));
                    a = Math.copySign(side, a == 0 ? 1 : a);
                    b = Math.copySign(side, b == 0 ? 1 : b);
                }
                return rectangle(a, b, u, v);
            }
            case TRIANGLE -> {
                if (square) b = Math.copySign(Math.abs(a) * Math.sqrt(3) / 2, b == 0 ? 1 : b);
                return triangle(a, b, u, v);
            }
            case ELLIPSE -> {
                if (square) {
                    double r = Math.max(Math.abs(a), Math.abs(b));
                    return ellipse(r, r, u, v);
                }
                return ellipse(Math.abs(a), Math.abs(b), u, v);
            }
            default -> {
                return regular(Math.hypot(a, b), Math.atan2(b, a), u, v);
            }
        }
    }

    public List<Vec3> outlineTyped(String typed) {
        if (anchor == null) return null;
        try {
            String text = typed.trim();
            Double angle = null;
            int at = text.indexOf('<');
            if (at >= 0) {
                angle = Double.parseDouble(text.substring(at + 1).trim());
                text = text.substring(0, at).trim();
            }
            String[] parts = text.split(",");
            double first = Double.parseDouble(parts[0].trim());
            Double second = parts.length > 1 ? Double.parseDouble(parts[1].trim()) : null;
            Vec3 u = plane[2], v = plane[3];
            double sa = 1, sb = 1;
            if (angle != null) {
                double t = Math.toRadians(angle);
                Vec3 ru = u.scale(Math.cos(t)).add(v.scale(Math.sin(t)));
                Vec3 rv = v.scale(Math.cos(t)).sub(u.scale(Math.sin(t)));
                u = ru;
                v = rv;
            } else if (hoverPoint != null) {
                Vec3 d = hoverPoint.sub(plane[0]);
                if (d.dot(plane[2]) < 0) sa = -1;
                if (d.dot(plane[3]) < 0) sb = -1;
            }
            return switch (shape) {
                case RECTANGLE -> rectangle(sa * first, sb * (second != null ? second : first), u, v);
                case TRIANGLE -> triangle(sa * first, sb * (second != null ? second : first * Math.sqrt(3) / 2), u, v);
                case ELLIPSE -> ellipse(first, second != null ? second : first, u, v);
                default -> {
                    double start = 0;
                    if (angle == null && hoverPoint != null) {
                        Vec3 d = hoverPoint.sub(plane[0]);
                        start = Math.atan2(d.dot(plane[3]), d.dot(plane[2]));
                    }
                    yield regular(first, start, u, v);
                }
            };
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            return null;
        }
    }

    private List<Vec3> rectangle(double a, double b, Vec3 u, Vec3 v) {
        if (Math.abs(a) < 1e-9 || Math.abs(b) < 1e-9) return null;
        Vec3 o = plane[0];
        List<Vec3> pts = new ArrayList<>();
        pts.add(o);
        pts.add(o.add(u.scale(a)));
        pts.add(o.add(u.scale(a)).add(v.scale(b)));
        pts.add(o.add(v.scale(b)));
        return pts;
    }

    private List<Vec3> triangle(double a, double b, Vec3 u, Vec3 v) {
        if (Math.abs(a) < 1e-9 || Math.abs(b) < 1e-9) return null;
        Vec3 o = plane[0];
        List<Vec3> pts = new ArrayList<>();
        pts.add(o);
        pts.add(o.add(u.scale(a)));
        pts.add(o.add(u.scale(a / 2)).add(v.scale(b)));
        return pts;
    }

    private List<Vec3> ellipse(double ra, double rb, Vec3 u, Vec3 v) {
        if (ra < 1e-9 || rb < 1e-9) return null;
        List<Vec3> pts = new ArrayList<>();
        for (int k = 0; k < circleSegments; k++) {
            double t = 2 * Math.PI * k / circleSegments;
            pts.add(plane[0].add(u.scale(ra * Math.cos(t))).add(v.scale(rb * Math.sin(t))));
        }
        return pts;
    }

    private List<Vec3> regular(double radius, double startAngle, Vec3 u, Vec3 v) {
        if (radius < 1e-9) return null;
        int n = shape == Shape.CIRCLE ? circleSegments : polygonSides;
        List<Vec3> pts = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            double t = startAngle + 2 * Math.PI * k / n;
            pts.add(plane[0].add(u.scale(radius * Math.cos(t))).add(v.scale(radius * Math.sin(t))));
        }
        return pts;
    }

    private void refresh() {
        preview.getChildren().clear();
        if (anchor == null || projector == null) return;
        double scale = 0.006 * Math.max(1, anchor.world.distance(projector.cameraPosition()));
        Sphere s = new Sphere(scale * 1.4, 12);
        s.setMaterial(ANCHOR);
        s.setTranslateX(anchor.world.x);
        s.setTranslateY(anchor.world.y);
        s.setTranslateZ(anchor.world.z);
        preview.getChildren().add(s);
        List<Vec3> pts = outline();
        if (pts == null) return;
        List<Vec3[]> segments = new ArrayList<>();
        for (int i = 0; i < pts.size(); i++) segments.add(new Vec3[]{pts.get(i), pts.get((i + 1) % pts.size())});
        MeshView v = new MeshView(TubeMesh.build(segments, scale * 0.45));
        v.setMaterial(OUTLINE);
        v.setCullFace(CullFace.NONE);
        preview.getChildren().add(v);
    }
}
