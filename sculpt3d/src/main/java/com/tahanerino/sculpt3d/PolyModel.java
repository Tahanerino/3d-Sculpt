package com.tahanerino.sculpt3d;

import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.TriangleMesh;
import javafx.scene.shape.VertexFormat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class PolyModel extends SceneObject {

    public static class Face {
        public int[] outer;
        public final List<int[]> holes = new ArrayList<>();

        public Face(int[] outer) { this.outer = outer; }

        public List<int[]> loops() {
            List<int[]> all = new ArrayList<>();
            all.add(outer);
            all.addAll(holes);
            return all;
        }

        Face copy() {
            Face f = new Face(outer.clone());
            for (int[] h : holes) f.holes.add(h.clone());
            return f;
        }
    }

    private static final double MERGE_DISTANCE = 1e-6;
    private static final double EDGE_RADIUS = 0.012;
    private static final double PLANE_EPS = 1e-5;

    public final List<Vec3> vertices;
    public final List<Face> faces = new ArrayList<>();

    private final PhongMaterial frontMaterial = new PhongMaterial();
    private final PhongMaterial backMaterial = new PhongMaterial(Color.web("#7f8fa6"));
    private final PhongMaterial edgeMaterial = new PhongMaterial(Color.web("#15171a"));
    private final PhongMaterial edgeSelectedMaterial = new PhongMaterial(Color.web("#ffd23f"));
    private final PhongMaterial highlightMaterial = new PhongMaterial(Color.web("#5b8cff"));
    private final MeshView frontView = new MeshView();
    private final MeshView backView = new MeshView();
    private final MeshView edgeView = new MeshView();
    private final MeshView highlightView = new MeshView();
    private final MeshView selectionView = new MeshView();
    private final PhongMaterial selectionMaterial = new PhongMaterial(Color.web("#ff4d4d"));
    private final List<MeshView> pickables = List.of(frontView, backView);
    private int[] triangleFace = new int[0];
    private int highlighted = -1;
    private Color faceColor = Color.web("#e6e0d6");

    public PolyModel() {
        this(new ArrayList<>(), new ArrayList<>());
    }

    public PolyModel(List<Vec3> vertices, List<int[]> outerLoops) {
        this.vertices = vertices;
        for (int[] loop : outerLoops) faces.add(new Face(loop));
        frontMaterial.setSpecularColor(Color.web("#202020"));
        backMaterial.setSpecularColor(Color.web("#202020"));
        frontView.setMaterial(frontMaterial);
        frontView.setCullFace(CullFace.BACK);
        backView.setMaterial(backMaterial);
        backView.setCullFace(CullFace.BACK);
        edgeView.setMaterial(edgeMaterial);
        edgeView.setCullFace(CullFace.NONE);
        edgeView.setMouseTransparent(true);
        highlightView.setMaterial(highlightMaterial);
        highlightView.setCullFace(CullFace.NONE);
        highlightView.setMouseTransparent(true);
        selectionView.setMaterial(selectionMaterial);
        selectionView.setCullFace(CullFace.NONE);
        selectionView.setMouseTransparent(true);
        node.getChildren().addAll(frontView, backView, edgeView, highlightView, selectionView);
        setFaceColor(faceColor);
        rebuild();
    }

    @Override
    public List<MeshView> getPickables() { return pickables; }

    @Override
    public void setSelected(boolean selected) {
        edgeView.setMaterial(selected ? edgeSelectedMaterial : edgeMaterial);
    }

    @Override
    public String toString() { return label + "  (" + faces.size() + " faces)"; }

    public Color getFaceColor() { return faceColor; }

    public void setFaceColor(Color color) {
        faceColor = color;
        frontMaterial.setDiffuseColor(color);
    }

    public int faceAtTriangle(int triangle) {
        return triangle >= 0 && triangle < triangleFace.length ? triangleFace[triangle] : -1;
    }

    public int addVertex(Vec3 local) {
        for (int i = 0; i < vertices.size(); i++) {
            if (vertices.get(i).distance(local) < MERGE_DISTANCE) return i;
        }
        vertices.add(new Vec3(local));
        return vertices.size() - 1;
    }

    public int insertOnEdge(int a, int b, Vec3 local) {
        int v = addVertex(local);
        if (v == a || v == b) return v;
        for (Face f : faces) {
            f.outer = insertIntoLoop(f.outer, a, b, v);
            for (int h = 0; h < f.holes.size(); h++) f.holes.set(h, insertIntoLoop(f.holes.get(h), a, b, v));
        }
        return v;
    }

    private static int[] insertIntoLoop(int[] loop, int a, int b, int v) {
        int m = loop.length;
        for (int i = 0; i < m; i++) {
            int u = loop[i], w = loop[(i + 1) % m];
            if ((u == a && w == b) || (u == b && w == a)) {
                int[] grown = new int[m + 1];
                System.arraycopy(loop, 0, grown, 0, i + 1);
                grown[i + 1] = v;
                System.arraycopy(loop, i + 1, grown, i + 2, m - i - 1);
                return grown;
            }
        }
        return loop;
    }

    public void addPolygon(int[] loop) {
        faces.add(new Face(loop.clone()));
    }

    public boolean hasDirectedEdge(int a, int b) {
        for (Face f : faces) {
            for (int[] loop : f.loops()) {
                int m = loop.length;
                for (int i = 0; i < m; i++) {
                    if (loop[i] == a && loop[(i + 1) % m] == b) return true;
                }
            }
        }
        return false;
    }

    public List<int[]> edges() {
        Set<Long> seen = new HashSet<>();
        List<int[]> result = new ArrayList<>();
        for (Face f : faces) {
            for (int[] loop : f.loops()) {
                int m = loop.length;
                for (int i = 0; i < m; i++) {
                    int a = loop[i], b = loop[(i + 1) % m];
                    if (seen.add(edgeKey(a, b))) result.add(new int[]{a, b});
                }
            }
        }
        return result;
    }

    private static long edgeKey(int a, int b) {
        return a < b ? ((long) a << 32) | b : ((long) b << 32) | a;
    }

    public Object[] snapshot() {
        double[] v = new double[vertices.size() * 3];
        for (int i = 0; i < vertices.size(); i++) {
            Vec3 p = vertices.get(i);
            v[i * 3] = p.x;
            v[i * 3 + 1] = p.y;
            v[i * 3 + 2] = p.z;
        }
        List<Face> copy = new ArrayList<>();
        for (Face f : faces) copy.add(f.copy());
        return new Object[]{v, copy};
    }

    @SuppressWarnings("unchecked")
    public void restore(Object[] state) {
        double[] v = (double[]) state[0];
        vertices.clear();
        for (int i = 0; i < v.length; i += 3) vertices.add(new Vec3(v[i], v[i + 1], v[i + 2]));
        faces.clear();
        for (Face f : (List<Face>) state[1]) faces.add(f.copy());
        highlighted = -1;
        rebuild();
    }

    public List<Vec3> points(int[] loop) {
        List<Vec3> pts = new ArrayList<>();
        for (int i : loop) pts.add(vertices.get(i));
        return pts;
    }

    public Vec3 faceNormal(int face) {
        return newellNormal(points(faces.get(face).outer)).normalized();
    }

    public Vec3 faceCentroid(int face) {
        Vec3 c = new Vec3();
        int[] loop = faces.get(face).outer;
        for (int i : loop) c.addInPlace(vertices.get(i));
        return c.scale(1.0 / loop.length);
    }

    public static Vec3 newellNormal(List<Vec3> pts) {
        double nx = 0, ny = 0, nz = 0;
        int m = pts.size();
        for (int i = 0; i < m; i++) {
            Vec3 c = pts.get(i), n = pts.get((i + 1) % m);
            nx += (c.y - n.y) * (c.z + n.z);
            ny += (c.z - n.z) * (c.x + n.x);
            nz += (c.x - n.x) * (c.y + n.y);
        }
        return new Vec3(nx, ny, nz);
    }

    private static Vec3[] basis(Vec3 n) {
        Vec3 helper = Math.abs(n.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 u = helper.cross(n).normalized();
        return new Vec3[]{u, n.cross(u)};
    }

    public static List<int[]> triangulate(List<Vec3> pts) {
        return triangulate(pts, List.of());
    }

    public static List<int[]> triangulate(List<Vec3> outer, List<List<Vec3>> holes) {
        Vec3 n = newellNormal(outer);
        if (n.length() < 1e-12) return null;
        n = n.normalized();
        Vec3[] uv = basis(n);
        List<double[]> flat = new ArrayList<>();
        List<Vec3> all = new ArrayList<>(outer);
        for (List<Vec3> h : holes) all.addAll(h);
        for (Vec3 p : all) flat.add(new double[]{p.dot(uv[0]), p.dot(uv[1])});

        List<Integer> outerIdx = new ArrayList<>();
        for (int i = 0; i < outer.size(); i++) outerIdx.add(i);
        List<List<Integer>> holeIdx = new ArrayList<>();
        int offset = outer.size();
        double expected = Math.abs(Triangulator.signedArea(flat, outerIdx));
        for (List<Vec3> h : holes) {
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < h.size(); i++) idx.add(offset + i);
            offset += h.size();
            holeIdx.add(idx);
            expected -= Math.abs(Triangulator.signedArea(flat, idx));
        }
        List<Integer> loop = holeIdx.isEmpty() ? outerIdx : Triangulator.bridgeHoles(flat, outerIdx, holeIdx);
        if (loop == null) return null;
        List<int[]> tris = Triangulator.triangulate(flat, loop);
        double area = 0;
        for (int[] t : tris) area += Math.abs(Triangulator.cross(flat.get(t[0]), flat.get(t[1]), flat.get(t[2]))) / 2;
        if (expected <= 1e-12 || Math.abs(area - expected) > 1e-6 * Math.max(1, expected)) return null;
        for (int[] t : tris) {
            Vec3 a = all.get(t[0]), b = all.get(t[1]), c = all.get(t[2]);
            if (b.sub(a).cross(c.sub(a)).dot(n) < 0) {
                int tmp = t[1]; t[1] = t[2]; t[2] = tmp;
            }
        }
        return tris;
    }

    public List<int[]> triangulateFace(Face f) {
        List<List<Vec3>> holes = new ArrayList<>();
        for (int[] h : f.holes) holes.add(points(h));
        List<int[]> local = triangulate(points(f.outer), holes);
        if (local == null) return null;
        List<Integer> map = new ArrayList<>();
        for (int[] loop : f.loops()) for (int i : loop) map.add(i);
        List<int[]> result = new ArrayList<>();
        for (int[] t : local) result.add(new int[]{map.get(t[0]), map.get(t[1]), map.get(t[2])});
        return result;
    }

    public void setSelectedFaces(Set<Integer> selected) {
        selectionView.setMesh(selected == null || selected.isEmpty() ? null : overlayMesh(selected, 0.006));
    }

    public void setHighlightFaces(Set<Integer> preview, Color color) {
        highlightMaterial.setDiffuseColor(color);
        highlighted = -2;
        highlightView.setMesh(preview == null || preview.isEmpty() ? null : overlayMesh(preview, 0.004));
    }

    private TriangleMesh overlayMesh(Set<Integer> chosen, double lift) {
        TriangleMesh mesh = new TriangleMesh();
        mesh.getTexCoords().addAll(0, 0);
        for (int fi : chosen) {
            if (fi < 0 || fi >= faces.size()) continue;
            List<int[]> tris = triangulateFace(faces.get(fi));
            if (tris == null) continue;
            Vec3 n = faceNormal(fi).scale(lift);
            for (int side = 0; side < 2; side++) {
                Vec3 offset = side == 0 ? n : n.scale(-1);
                for (int[] t : tris) {
                    int base = mesh.getPoints().size() / 3;
                    for (int k = 0; k < 3; k++) {
                        Vec3 p = vertices.get(t[k]).add(offset);
                        mesh.getPoints().addAll((float) p.x, (float) p.y, (float) p.z);
                    }
                    mesh.getFaces().addAll(base, 0, base + 1, 0, base + 2, 0);
                }
            }
        }
        return mesh;
    }

    public static boolean isFlat(List<Vec3> pts) {
        Vec3 n = newellNormal(pts);
        if (n.length() < 1e-12) return false;
        n = n.normalized();
        Vec3 c = new Vec3();
        for (Vec3 p : pts) c.addInPlace(p);
        c = c.scale(1.0 / pts.size());
        double extent = 0;
        for (Vec3 p : pts) extent = Math.max(extent, p.distance(c));
        for (Vec3 p : pts) {
            if (Math.abs(p.sub(c).dot(n)) > 1e-6 * Math.max(1, extent)) return false;
        }
        return true;
    }

    public boolean overlapsCoplanarFace(int[] loop) {
        List<Vec3> pts = points(loop);
        Vec3 n = newellNormal(pts).normalized();
        Vec3[] uv = basis(n);
        List<double[]> mine = new ArrayList<>();
        for (Vec3 p : pts) mine.add(new double[]{p.dot(uv[0]), p.dot(uv[1])});
        for (int fi = 0; fi < faces.size(); fi++) {
            Vec3 fn = faceNormal(fi);
            if (Math.abs(Math.abs(fn.dot(n)) - 1) > 1e-6) continue;
            if (Math.abs(vertices.get(faces.get(fi).outer[0]).sub(pts.get(0)).dot(n)) > PLANE_EPS) continue;
            Face f = faces.get(fi);
            for (int[] other : f.loops()) {
                List<double[]> theirs = flatten(other, uv);
                for (int i = 0; i < mine.size(); i++) {
                    for (int j = 0; j < theirs.size(); j++) {
                        if (Triangulator.properIntersect(mine.get(i), mine.get((i + 1) % mine.size()),
                                theirs.get(j), theirs.get((j + 1) % theirs.size()))) return true;
                    }
                }
            }
            List<int[]> tris = triangulateFace(f);
            if (tris == null || tris.isEmpty()) continue;
            int[] t = tris.get(0);
            double best = -1;
            for (int[] cand : tris) {
                double area = newellNormal(List.of(vertices.get(cand[0]), vertices.get(cand[1]), vertices.get(cand[2]))).length();
                if (area > best) { best = area; t = cand; }
            }
            Vec3 inner = vertices.get(t[0]).add(vertices.get(t[1])).add(vertices.get(t[2])).scale(1.0 / 3);
            if (Triangulator.inside(mine, sequence(mine.size()), new double[]{inner.dot(uv[0]), inner.dot(uv[1])})) return true;
        }
        return false;
    }

    public void setHighlight(int face, boolean danger) {
        highlightMaterial.setDiffuseColor(Color.web(danger ? "#ff4d4d" : "#5b8cff"));
        setHighlight(face);
    }

    public void removeFaces(Set<Integer> doomed) {
        List<Face> keep = new ArrayList<>();
        for (int i = 0; i < faces.size(); i++) if (!doomed.contains(i)) keep.add(faces.get(i));
        faces.clear();
        faces.addAll(keep);
        highlighted = -1;
        compact();
        rebuild();
    }

    public Set<Integer> connectedFaces(int start) {
        Map<Long, List<Integer>> byEdge = new HashMap<>();
        for (int fi = 0; fi < faces.size(); fi++) {
            for (int[] loop : faces.get(fi).loops()) {
                for (int i = 0; i < loop.length; i++) {
                    byEdge.computeIfAbsent(edgeKey(loop[i], loop[(i + 1) % loop.length]), k -> new ArrayList<>()).add(fi);
                }
            }
        }
        Set<Integer> seen = new HashSet<>();
        List<Integer> stack = new ArrayList<>();
        stack.add(start);
        while (!stack.isEmpty()) {
            int fi = stack.remove(stack.size() - 1);
            if (!seen.add(fi)) continue;
            for (int[] loop : faces.get(fi).loops()) {
                for (int i = 0; i < loop.length; i++) {
                    for (int other : byEdge.get(edgeKey(loop[i], loop[(i + 1) % loop.length]))) {
                        if (!seen.contains(other)) stack.add(other);
                    }
                }
            }
        }
        return seen;
    }

    public void flipFace(int fi) {
        Face f = faces.get(fi);
        f.outer = reversed(f.outer);
        for (int h = 0; h < f.holes.size(); h++) f.holes.set(h, reversed(f.holes.get(h)));
        int keep = highlighted;
        highlighted = -1;
        rebuild();
        setHighlight(keep);
    }

    public void setHighlight(int face) {
        if (face == highlighted) return;
        highlighted = face;
        if (face < 0 || face >= faces.size()) {
            highlightView.setMesh(null);
            return;
        }
        List<int[]> tris = triangulateFace(faces.get(face));
        if (tris == null) {
            highlightView.setMesh(null);
            return;
        }
        Vec3 n = faceNormal(face).scale(0.004);
        TriangleMesh mesh = new TriangleMesh();
        mesh.getTexCoords().addAll(0, 0);
        for (int side = 0; side < 2; side++) {
            Vec3 offset = side == 0 ? n : n.scale(-1);
            for (int[] t : tris) {
                int base = mesh.getPoints().size() / 3;
                for (int k = 0; k < 3; k++) {
                    Vec3 p = vertices.get(t[k]).add(offset);
                    mesh.getPoints().addAll((float) p.x, (float) p.y, (float) p.z);
                }
                mesh.getFaces().addAll(base, 0, base + 1, 0, base + 2, 0);
            }
        }
        highlightView.setMesh(mesh);
    }

    public void rebuild() {
        int nv = vertices.size();
        float[] points = new float[nv * 3];
        for (int i = 0; i < nv; i++) {
            Vec3 p = vertices.get(i);
            points[i * 3] = (float) p.x;
            points[i * 3 + 1] = (float) p.y;
            points[i * 3 + 2] = (float) p.z;
        }
        float[] normals = new float[faces.size() * 3];
        List<int[]> tris = new ArrayList<>();
        for (int fi = 0; fi < faces.size(); fi++) {
            Vec3 n = faceNormal(fi);
            normals[fi * 3] = (float) n.x;
            normals[fi * 3 + 1] = (float) n.y;
            normals[fi * 3 + 2] = (float) n.z;
            List<int[]> local = triangulateFace(faces.get(fi));
            if (local == null) continue;
            for (int[] t : local) tris.add(new int[]{t[0], t[1], t[2], fi});
        }
        float[] backNormals = new float[normals.length];
        for (int i = 0; i < normals.length; i++) backNormals[i] = -normals[i];

        triangleFace = new int[tris.size()];
        int[] front = new int[tris.size() * 9];
        int[] back = new int[tris.size() * 9];
        for (int i = 0; i < tris.size(); i++) {
            int[] t = tris.get(i);
            triangleFace[i] = t[3];
            int[] f = {t[0], t[3], 0, t[1], t[3], 0, t[2], t[3], 0};
            int[] b = {t[0], t[3], 0, t[2], t[3], 0, t[1], t[3], 0};
            System.arraycopy(f, 0, front, i * 9, 9);
            System.arraycopy(b, 0, back, i * 9, 9);
        }
        frontView.setMesh(faceMesh(points, normals, front));
        backView.setMesh(faceMesh(points, backNormals, back));

        List<Vec3[]> segments = new ArrayList<>();
        for (int[] e : edges()) segments.add(new Vec3[]{vertices.get(e[0]), vertices.get(e[1])});
        edgeView.setMesh(TubeMesh.build(segments, EDGE_RADIUS));
        int h = highlighted;
        highlighted = -1;
        setHighlight(h);
    }

    private static TriangleMesh faceMesh(float[] points, float[] normals, int[] faceArr) {
        TriangleMesh mesh = new TriangleMesh(VertexFormat.POINT_NORMAL_TEXCOORD);
        mesh.getPoints().setAll(points);
        mesh.getNormals().setAll(normals);
        mesh.getTexCoords().setAll(0, 0);
        mesh.getFaces().setAll(faceArr);
        return mesh;
    }

    public int findHostFace(int[] loop) {
        List<Vec3> pts = points(loop);
        List<int[]> tris = triangulate(pts);
        if (tris == null) return -1;
        int[] t = tris.get(0);
        Vec3 inner = pts.get(t[0]).add(pts.get(t[1])).add(pts.get(t[2])).scale(1.0 / 3);
        for (int fi = 0; fi < faces.size(); fi++) {
            Vec3 n = faceNormal(fi);
            Vec3 origin = vertices.get(faces.get(fi).outer[0]);
            boolean coplanar = true;
            for (Vec3 p : pts) coplanar &= Math.abs(p.sub(origin).dot(n)) < PLANE_EPS;
            if (!coplanar) continue;
            Vec3[] uv = basis(n);
            if (insideFace(faces.get(fi), uv, new double[]{inner.dot(uv[0]), inner.dot(uv[1])})) return fi;
        }
        return -1;
    }

    private boolean insideFace(Face f, Vec3[] uv, double[] p) {
        if (!Triangulator.inside(flatten(f.outer, uv), sequence(f.outer.length), p)) return false;
        for (int[] h : f.holes) {
            if (Triangulator.inside(flatten(h, uv), sequence(h.length), p)) return false;
        }
        return true;
    }

    private List<double[]> flatten(int[] loop, Vec3[] uv) {
        List<double[]> flat = new ArrayList<>();
        for (int i : loop) flat.add(new double[]{vertices.get(i).dot(uv[0]), vertices.get(i).dot(uv[1])});
        return flat;
    }

    private static List<Integer> sequence(int n) {
        List<Integer> s = new ArrayList<>();
        for (int i = 0; i < n; i++) s.add(i);
        return s;
    }

    // Split a face by a coplanar loop: walk the regions of the planar graph formed by both boundaries
    public String splitFace(int fi, int[] newLoop) {
        Face host = faces.get(fi);
        Vec3 n = faceNormal(fi);
        Vec3[] uv = basis(n);
        List<int[]> loops = host.loops();
        loops.add(newLoop);

        Map<Integer, double[]> flat = new HashMap<>();
        for (int[] loop : loops) for (int v : loop) flat.put(v, new double[]{vertices.get(v).dot(uv[0]), vertices.get(v).dot(uv[1])});

        Set<Long> edgeSet = new HashSet<>();
        for (int[] loop : loops) {
            for (int i = 0; i < loop.length; i++) edgeSet.add(edgeKey(loop[i], loop[(i + 1) % loop.length]));
        }
        List<int[]> edgeList = splitEdgesAtVertices(edgeSet, flat);
        for (int i = 0; i < edgeList.size(); i++) {
            for (int j = i + 1; j < edgeList.size(); j++) {
                int[] e1 = edgeList.get(i), e2 = edgeList.get(j);
                if (e1[0] == e2[0] || e1[0] == e2[1] || e1[1] == e2[0] || e1[1] == e2[1]) continue;
                if (Triangulator.properIntersect(flat.get(e1[0]), flat.get(e1[1]), flat.get(e2[0]), flat.get(e2[1]))) {
                    return "The new outline crosses the face boundary";
                }
            }
        }

        Map<Integer, List<Integer>> around = new HashMap<>();
        for (int[] e : edgeList) {
            around.computeIfAbsent(e[0], k -> new ArrayList<>()).add(e[1]);
            around.computeIfAbsent(e[1], k -> new ArrayList<>()).add(e[0]);
        }
        for (Map.Entry<Integer, List<Integer>> entry : around.entrySet()) {
            double[] c = flat.get(entry.getKey());
            entry.getValue().sort((a, b) -> Double.compare(
                    Math.atan2(flat.get(a)[1] - c[1], flat.get(a)[0] - c[0]),
                    Math.atan2(flat.get(b)[1] - c[1], flat.get(b)[0] - c[0])));
        }

        List<List<Integer>> positive = new ArrayList<>();
        List<List<Integer>> negative = new ArrayList<>();
        Set<Long> used = new HashSet<>();
        for (int[] e : edgeList) {
            for (int dir = 0; dir < 2; dir++) {
                int u0 = dir == 0 ? e[0] : e[1], v0 = dir == 0 ? e[1] : e[0];
                if (used.contains(((long) u0 << 32) | v0)) continue;
                List<Integer> cycle = new ArrayList<>();
                int u = u0, v = v0;
                int guard = 0;
                do {
                    used.add(((long) u << 32) | v);
                    cycle.add(u);
                    List<Integer> nb = around.get(v);
                    int k = nb.indexOf(u);
                    int w = nb.get((k - 1 + nb.size()) % nb.size());
                    u = v;
                    v = w;
                } while ((u != u0 || v != v0) && guard++ < 100000);
                List<double[]> pts = new ArrayList<>();
                for (int x : cycle) pts.add(flat.get(x));
                double area = Triangulator.signedArea(pts, sequence(pts.size()));
                if (area > 1e-12) positive.add(cycle);
                else if (area < -1e-12) negative.add(cycle);
            }
        }

        List<List<Integer>> kept = new ArrayList<>();
        for (List<Integer> cycle : positive) {
            double[] inner = interiorPoint(cycle, flat);
            if (inner != null && insideFace(host, uv, inner)) kept.add(cycle);
        }
        if (kept.size() < 2) return "That outline traces an existing face exactly, so nothing was added";

        List<Face> created = new ArrayList<>();
        for (List<Integer> cycle : kept) created.add(new Face(cycle.stream().mapToInt(Integer::intValue).toArray()));
        for (List<Integer> hole : negative) {
            int best = -1;
            double bestArea = Double.MAX_VALUE;
            for (int k = 0; k < kept.size(); k++) {
                List<Integer> face = kept.get(k);
                Integer probe = null;
                for (int v : hole) if (!face.contains(v)) { probe = v; break; }
                if (probe == null) continue;
                List<double[]> pts = new ArrayList<>();
                for (int x : face) pts.add(flat.get(x));
                if (!Triangulator.inside(pts, sequence(pts.size()), flat.get(probe))) continue;
                double area = Triangulator.signedArea(pts, sequence(pts.size()));
                if (area < bestArea) {
                    bestArea = area;
                    best = k;
                }
            }
            if (best >= 0) created.get(best).holes.add(hole.stream().mapToInt(Integer::intValue).toArray());
        }
        faces.remove(fi);
        faces.addAll(created);
        return null;
    }

    private List<int[]> splitEdgesAtVertices(Set<Long> edgeSet, Map<Integer, double[]> flat) {
        List<int[]> pending = new ArrayList<>();
        for (long key : edgeSet) pending.add(new int[]{(int) (key >>> 32), (int) key});
        List<int[]> done = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        while (!pending.isEmpty()) {
            int[] e = pending.remove(pending.size() - 1);
            double[] a = flat.get(e[0]), b = flat.get(e[1]);
            int split = -1;
            for (Map.Entry<Integer, double[]> entry : flat.entrySet()) {
                int v = entry.getKey();
                if (v == e[0] || v == e[1]) continue;
                double[] p = entry.getValue();
                double len2 = (b[0] - a[0]) * (b[0] - a[0]) + (b[1] - a[1]) * (b[1] - a[1]);
                double t = ((p[0] - a[0]) * (b[0] - a[0]) + (p[1] - a[1]) * (b[1] - a[1])) / len2;
                if (t <= 1e-9 || t >= 1 - 1e-9) continue;
                if (Math.abs(Triangulator.cross(a, b, p)) / Math.sqrt(len2) < 1e-7) { split = v; break; }
            }
            if (split >= 0) {
                pending.add(new int[]{e[0], split});
                pending.add(new int[]{split, e[1]});
            } else if (seen.add(edgeKey(e[0], e[1]))) {
                done.add(e);
            }
        }
        return done;
    }

    private static double[] interiorPoint(List<Integer> cycle, Map<Integer, double[]> flat) {
        List<double[]> pts = new ArrayList<>();
        for (int x : cycle) pts.add(flat.get(x));
        List<int[]> tris = Triangulator.triangulate(pts, sequence(pts.size()));
        double[] best = null;
        double bestArea = 0;
        for (int[] t : tris) {
            double area = Math.abs(Triangulator.cross(pts.get(t[0]), pts.get(t[1]), pts.get(t[2])));
            if (area > bestArea) {
                bestArea = area;
                double[] a = pts.get(t[0]), b = pts.get(t[1]), c = pts.get(t[2]);
                best = new double[]{(a[0] + b[0] + c[0]) / 3, (a[1] + b[1] + c[1]) / 3};
            }
        }
        return best;
    }

    private boolean edgeShared(int fi, int a, int b) {
        for (int g = 0; g < faces.size(); g++) {
            if (g == fi) continue;
            for (int[] loop : faces.get(g).loops()) {
                for (int i = 0; i < loop.length; i++) {
                    int u = loop[i], w = loop[(i + 1) % loop.length];
                    if ((u == a && w == b) || (u == b && w == a)) return true;
                }
            }
        }
        return false;
    }

    public void pushPull(int fi, double distance) {
        if (Math.abs(distance) < 1e-9) return;
        Face face = faces.get(fi);
        boolean standalone = true;
        for (int[] loop : face.loops()) {
            for (int i = 0; i < loop.length && standalone; i++) {
                if (edgeShared(fi, loop[i], loop[(i + 1) % loop.length])) standalone = false;
            }
        }
        double d = distance;
        if (standalone && d < 0) {
            face.outer = reversed(face.outer);
            for (int h = 0; h < face.holes.size(); h++) face.holes.set(h, reversed(face.holes.get(h)));
            d = -d;
        }
        Vec3 n = faceNormal(fi);

        Map<Integer, Integer> lifted = new HashMap<>();
        for (int[] loop : face.loops()) {
            for (int v : loop) {
                if (lifted.containsKey(v)) continue;
                vertices.add(vertices.get(v).add(n.scale(d)));
                lifted.put(v, vertices.size() - 1);
            }
        }

        Face bottom = null;
        if (standalone) {
            bottom = new Face(reversed(face.outer));
            for (int[] h : face.holes) bottom.holes.add(reversed(h));
        }
        List<int[]> sides = new ArrayList<>();
        for (int[] loop : face.loops()) {
            for (int i = 0; i < loop.length; i++) {
                int a = loop[i], b = loop[(i + 1) % loop.length];
                sides.add(new int[]{a, b, lifted.get(b), lifted.get(a)});
            }
        }
        Face top = new Face(mapLoop(face.outer, lifted));
        for (int[] h : face.holes) top.holes.add(mapLoop(h, lifted));
        faces.set(fi, top);
        if (bottom != null) faces.add(bottom);

        Set<Integer> touched = new HashSet<>(lifted.keySet());
        for (int[] side : sides) {
            if (!mergeIntoCoplanarNeighbor(side, top)) faces.add(new Face(side));
        }
        healVertices(touched);
        compact();
        rebuild();
    }

    private boolean mergeIntoCoplanarNeighbor(int[] side, Face top) {
        int a = side[0], b = side[1], b2 = side[2], a2 = side[3];
        Vec3 sn = newellNormal(points(side)).normalized();
        Vec3 origin = vertices.get(a);
        for (Face f : faces) {
            if (f == top) continue;
            Vec3 fn = newellNormal(points(f.outer)).normalized();
            if (Math.abs(Math.abs(fn.dot(sn)) - 1) > 1e-6) continue;
            if (Math.abs(vertices.get(f.outer[0]).sub(origin).dot(fn)) > PLANE_EPS) continue;
            List<int[]> loops = f.loops();
            for (int li = 0; li < loops.size(); li++) {
                int[] loop = loops.get(li);
                int m = loop.length;
                for (int i = 0; i < m; i++) {
                    int u = loop[i], w = loop[(i + 1) % m];
                    if (!((u == a && w == b) || (u == b && w == a))) continue;
                    int uLift = u == a ? a2 : b2, wLift = w == a ? a2 : b2;
                    int[] grown = new int[m + 2];
                    System.arraycopy(loop, 0, grown, 0, i + 1);
                    grown[i + 1] = uLift;
                    grown[i + 2] = wLift;
                    System.arraycopy(loop, i + 1, grown, i + 3, m - i - 1);
                    if (li == 0) f.outer = grown;
                    else f.holes.set(li - 1, grown);
                    return true;
                }
            }
        }
        return false;
    }

    private void healVertices(Set<Integer> candidates) {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int v : candidates) {
                Set<Integer> neighbours = new HashSet<>();
                boolean used = false;
                boolean straight = true;
                for (Face f : faces) {
                    for (int[] loop : f.loops()) {
                        for (int i = 0; i < loop.length; i++) {
                            if (loop[i] != v) continue;
                            used = true;
                            int p = loop[(i - 1 + loop.length) % loop.length], q = loop[(i + 1) % loop.length];
                            neighbours.add(p);
                            neighbours.add(q);
                            Vec3 dp = vertices.get(p).sub(vertices.get(v)), dq = vertices.get(q).sub(vertices.get(v));
                            if (dp.cross(dq).length() > 1e-9 * Math.max(1, dp.length() * dq.length())) straight = false;
                        }
                    }
                }
                if (!used || !straight || neighbours.size() != 2) continue;
                for (Face f : faces) {
                    f.outer = without(f.outer, v);
                    for (int h = 0; h < f.holes.size(); h++) f.holes.set(h, without(f.holes.get(h), v));
                }
                changed = true;
            }
        }
        faces.removeIf(f -> f.outer.length < 3);
        for (Face f : faces) f.holes.removeIf(h -> h.length < 3);
    }

    private void compact() {
        int[] map = new int[vertices.size()];
        java.util.Arrays.fill(map, -1);
        List<Vec3> kept = new ArrayList<>();
        for (Face f : faces) {
            for (int[] loop : f.loops()) {
                for (int v : loop) {
                    if (map[v] < 0) {
                        map[v] = kept.size();
                        kept.add(vertices.get(v));
                    }
                }
            }
        }
        if (kept.size() == vertices.size()) return;
        for (Face f : faces) {
            f.outer = remap(f.outer, map);
            for (int h = 0; h < f.holes.size(); h++) f.holes.set(h, remap(f.holes.get(h), map));
        }
        vertices.clear();
        vertices.addAll(kept);
    }

    private static int[] remap(int[] loop, int[] map) {
        int[] r = new int[loop.length];
        for (int i = 0; i < loop.length; i++) r[i] = map[loop[i]];
        return r;
    }

    private static int[] mapLoop(int[] loop, Map<Integer, Integer> map) {
        int[] r = new int[loop.length];
        for (int i = 0; i < loop.length; i++) r[i] = map.get(loop[i]);
        return r;
    }

    private static int[] without(int[] loop, int v) {
        int count = 0;
        for (int x : loop) if (x != v) count++;
        if (count == loop.length) return loop;
        int[] r = new int[count];
        int k = 0;
        for (int x : loop) if (x != v) r[k++] = x;
        return r;
    }

    static int[] reversed(int[] loop) {
        int[] r = loop.clone();
        for (int i = 0, j = r.length - 1; i < j; i++, j--) {
            int tmp = r[i]; r[i] = r[j]; r[j] = tmp;
        }
        return r;
    }

    public List<int[]> outerLoops() {
        List<int[]> result = new ArrayList<>();
        for (Face f : faces) result.add(f.outer);
        return result;
    }
}
