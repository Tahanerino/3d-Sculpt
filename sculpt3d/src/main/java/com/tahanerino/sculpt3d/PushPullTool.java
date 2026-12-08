package com.tahanerino.sculpt3d;

public class PushPullTool {

    private PolyModel model;
    private int face = -1;
    private Object[] before;
    private Vec3 center;
    private Vec3 normal;
    private double startParam;
    private double distance;
    private final StringBuilder typed = new StringBuilder();

    public boolean isActive() { return model != null; }
    public PolyModel getModel() { return model; }
    public double getDistance() { return distance; }
    public String getTyped() { return typed.toString(); }
    public Object[] getBefore() { return before; }

    public boolean begin(PolyModel target, int faceIndex, Vec3[] worldRay) {
        if (target == null || faceIndex < 0 || faceIndex >= target.faces.size()) return false;
        model = target;
        face = faceIndex;
        before = target.snapshot();
        center = target.faceCentroid(faceIndex);
        normal = target.faceNormal(faceIndex);
        Double t = paramAlongNormal(worldRay);
        startParam = t == null ? 0 : t;
        distance = 0;
        typed.setLength(0);
        target.setHighlight(-1);
        return true;
    }

    public void drag(Vec3[] worldRay) {
        if (!isActive() || typed.length() > 0) return;
        Double t = paramAlongNormal(worldRay);
        if (t == null) return;
        apply(t - startParam);
    }

    public void apply(double d) {
        distance = d;
        model.restore(before);
        model.pushPull(face, d);
    }

    private Double paramAlongNormal(Vec3[] worldRay) {
        Vec3 o = model.toLocal(worldRay[0]);
        Vec3 dir = model.toLocal(worldRay[0].add(worldRay[1])).sub(o).normalized();
        Vec3 w0 = center.sub(o);
        double b = normal.dot(dir), dn = normal.dot(w0), e = dir.dot(w0);
        double denom = 1 - b * b;
        if (denom < 1e-6) return null;
        return (b * e - dn) / denom;
    }

    public void type(char c) {
        if (!isActive()) return;
        if (Character.isDigit(c) || c == '.' || (c == '-' && typed.length() == 0)) typed.append(c);
        applyTyped();
    }

    public void backspace() {
        if (typed.length() > 0) typed.setLength(typed.length() - 1);
        applyTyped();
    }

    private void applyTyped() {
        try {
            if (typed.length() > 0) apply(Double.parseDouble(typed.toString()));
        } catch (NumberFormatException ignored) {
        }
    }

    public void cancel() {
        if (!isActive()) return;
        model.restore(before);
        reset();
    }

    public void reset() {
        model = null;
        face = -1;
        before = null;
        typed.setLength(0);
    }
}
