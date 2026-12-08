package com.tahanerino.sculpt3d;

import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.DrawMode;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.TriangleMesh;
import javafx.scene.shape.VertexFormat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class EditableMesh extends SceneObject {

    public final List<Vec3> positions;
    public final List<double[]> uvs;
    public final List<int[]> faces;

    private final int textureSize;
    private final WritableImage texture;
    private final PhongMaterial material;

    private static final int FACES_PER_CHUNK = 256;

    private static class Chunk {
        final TriangleMesh mesh = new TriangleMesh(VertexFormat.POINT_NORMAL_TEXCOORD);
        final MeshView view = new MeshView(mesh);
        final MeshView outline = new MeshView(mesh);
        int[] globalVerts;
        int[] localFaces;
        float[] points;
        float[] normals;
        int dirtyFrom = Integer.MAX_VALUE;
        int dirtyTo = -1;
    }

    private final List<Chunk> chunks = new ArrayList<>();
    private final List<MeshView> views = new ArrayList<>();
    private final PhongMaterial outlineMaterial = new PhongMaterial(Color.web("#ffd23f"));
    private int[][] vertexChunks;
    private int[][] vertexLocals;


    private int[][] vertexFaces;
    private int[][] vertexNeighbors;

    private final double[] normalScratch = new double[3];

    public EditableMesh(List<Vec3> positions, List<double[]> uvs, List<int[]> faces, int textureSize) {
        this.positions = positions;
        this.uvs = uvs;
        this.faces = faces;
        this.textureSize = textureSize;
        this.texture = new WritableImage(textureSize, textureSize);
        this.material = new PhongMaterial(Color.web("#b8b0a4"));
        this.material.setSpecularColor(Color.web("#2a2a2a"));
        this.material.setDiffuseMap(texture);
        fillTexture(Color.web("#c9c1b4"));
        sortVerticesAlongLongestAxis();
        buildAdjacency();
        buildChunks();
        rebuildAll();
    }

    public List<MeshView> getViews() { return views; }

    @Override
    public List<MeshView> getPickables() { return views; }
    public WritableImage getTexture() { return texture; }
    public int getTextureSize() { return textureSize; }
    public int vertexCount() { return positions.size(); }

    @Override
    public void setSelected(boolean selected) {
        for (Chunk c : chunks) c.outline.setVisible(selected);
    }

    @Override
    public String toString() { return label + "  (" + vertexCount() + " verts)"; }

    public double[] snapshotPositions() {
        int n = positions.size();
        double[] snap = new double[n * 3];
        for (int i = 0; i < n; i++) {
            Vec3 p = positions.get(i);
            snap[i * 3] = p.x;
            snap[i * 3 + 1] = p.y;
            snap[i * 3 + 2] = p.z;
        }
        return snap;
    }

    public void restorePositions(double[] snapshot) {
        int n = positions.size();
        for (int i = 0; i < n; i++) {
            positions.get(i).set(snapshot[i * 3], snapshot[i * 3 + 1], snapshot[i * 3 + 2]);
        }
        markAllDirty();
    }

    public int[] snapshotTexturePixels() {
        int[] buf = new int[textureSize * textureSize];
        texture.getPixelReader().getPixels(0, 0, textureSize, textureSize,
                PixelFormat.getIntArgbInstance(), buf, 0, textureSize);
        return buf;
    }

    public void restoreTexturePixels(int[] pixels) {
        texture.getPixelWriter().setPixels(0, 0, textureSize, textureSize,
                PixelFormat.getIntArgbInstance(), pixels, 0, textureSize);
    }

    // Sort vertices along the longest axis to keep a brush patch in a small index range
    private void sortVerticesAlongLongestAxis() {
        int n = positions.size();
        if (n == 0) return;
        double[] min = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE};
        double[] max = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (Vec3 p : positions) {
            min[0] = Math.min(min[0], p.x); max[0] = Math.max(max[0], p.x);
            min[1] = Math.min(min[1], p.y); max[1] = Math.max(max[1], p.y);
            min[2] = Math.min(min[2], p.z); max[2] = Math.max(max[2], p.z);
        }
        int axis = 0;
        for (int k = 1; k < 3; k++) {
            if (max[k] - min[k] > max[axis] - min[axis]) axis = k;
        }
        final int sortAxis = axis;

        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> Double.compare(coord(positions.get(a), sortAxis), coord(positions.get(b), sortAxis)));

        int[] newIndexOf = new int[n];
        List<Vec3> sortedPositions = new ArrayList<>(n);
        List<double[]> sortedUvs = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            newIndexOf[order[i]] = i;
            sortedPositions.add(positions.get(order[i]));
            sortedUvs.add(uvs.get(order[i]));
        }
        positions.clear();
        positions.addAll(sortedPositions);
        uvs.clear();
        uvs.addAll(sortedUvs);
        for (int[] f : faces) {
            f[0] = newIndexOf[f[0]];
            f[1] = newIndexOf[f[1]];
            f[2] = newIndexOf[f[2]];
        }
    }

    private static double coord(Vec3 p, int axis) {
        return axis == 0 ? p.x : (axis == 1 ? p.y : p.z);
    }

    public void buildAdjacency() {
        int n = positions.size();
        int[] faceCount = new int[n];
        for (int[] f : faces) {
            faceCount[f[0]]++;
            faceCount[f[1]]++;
            faceCount[f[2]]++;
        }
        vertexFaces = new int[n][];
        for (int i = 0; i < n; i++) vertexFaces[i] = new int[faceCount[i]];
        int[] fill = new int[n];
        for (int fi = 0; fi < faces.size(); fi++) {
            int[] f = faces.get(fi);
            for (int k = 0; k < 3; k++) {
                int v = f[k];
                vertexFaces[v][fill[v]++] = fi;
            }
        }

        vertexNeighbors = new int[n][];
        int[] seenBy = new int[n];
        Arrays.fill(seenBy, -1);
        for (int v = 0; v < n; v++) {
            int[] tmp = new int[vertexFaces[v].length * 2];
            int count = 0;
            for (int fi : vertexFaces[v]) {
                int[] f = faces.get(fi);
                for (int k = 0; k < 3; k++) {
                    int u = f[k];
                    if (u != v && seenBy[u] != v) {
                        seenBy[u] = v;
                        tmp[count++] = u;
                    }
                }
            }
            vertexNeighbors[v] = Arrays.copyOf(tmp, count);
        }
    }

    public int[] neighborsOf(int vertexIndex) { return vertexNeighbors[vertexIndex]; }

    public void vertexNormal(int vi, double[] out) {
        double sx = 0, sy = 0, sz = 0;
        for (int fi : vertexFaces[vi]) {
            int[] f = faces.get(fi);
            Vec3 a = positions.get(f[0]), b = positions.get(f[1]), c = positions.get(f[2]);
            double ux = b.x - a.x, uy = b.y - a.y, uz = b.z - a.z;
            double vx = c.x - a.x, vy = c.y - a.y, vz = c.z - a.z;
            sx += uy * vz - uz * vy;
            sy += uz * vx - ux * vz;
            sz += ux * vy - uy * vx;
        }
        double len = Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (len < 1e-12) {
            out[0] = 0; out[1] = 1; out[2] = 0;
        } else {
            out[0] = sx / len; out[1] = sy / len; out[2] = sz / len;
        }
    }

    // Split faces into small spatial chunks: one dirty index range per JavaFX mesh
    private void buildChunks() {
        int f = faces.size();
        double[] centroids = new double[f * 3];
        Integer[] order = new Integer[f];
        for (int i = 0; i < f; i++) {
            int[] t = faces.get(i);
            Vec3 a = positions.get(t[0]), b = positions.get(t[1]), c = positions.get(t[2]);
            centroids[i * 3] = (a.x + b.x + c.x) / 3;
            centroids[i * 3 + 1] = (a.y + b.y + c.y) / 3;
            centroids[i * 3 + 2] = (a.z + b.z + c.z) / 3;
            order[i] = i;
        }
        int n = positions.size();
        int[] stamp = new int[n];
        Arrays.fill(stamp, -1);
        int[] localOf = new int[n];
        splitFaces(order, 0, f, centroids, stamp, localOf);

        int[] count = new int[n];
        for (Chunk c : chunks) for (int v : c.globalVerts) count[v]++;
        vertexChunks = new int[n][];
        vertexLocals = new int[n][];
        for (int v = 0; v < n; v++) {
            vertexChunks[v] = new int[count[v]];
            vertexLocals[v] = new int[count[v]];
        }
        int[] fill = new int[n];
        for (int ci = 0; ci < chunks.size(); ci++) {
            int[] gv = chunks.get(ci).globalVerts;
            for (int k = 0; k < gv.length; k++) {
                int v = gv[k];
                vertexChunks[v][fill[v]] = ci;
                vertexLocals[v][fill[v]] = k;
                fill[v]++;
            }
        }

        for (Chunk c : chunks) {
            c.view.setMaterial(material);
            c.view.setCullFace(CullFace.BACK);
            c.outline.setDrawMode(DrawMode.LINE);
            c.outline.setCullFace(CullFace.NONE);
            c.outline.setMaterial(outlineMaterial);
            c.outline.setMouseTransparent(true);
            c.outline.setVisible(false);
            views.add(c.view);
            node.getChildren().add(c.view);
        }
        for (Chunk c : chunks) node.getChildren().add(c.outline);
    }

    private void splitFaces(Integer[] order, int from, int to, double[] centroids, int[] stamp, int[] localOf) {
        if (to - from <= FACES_PER_CHUNK) {
            createChunk(order, from, to, stamp, localOf);
            return;
        }
        double[] min = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE};
        double[] max = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (int i = from; i < to; i++) {
            for (int k = 0; k < 3; k++) {
                double c = centroids[order[i] * 3 + k];
                if (c < min[k]) min[k] = c;
                if (c > max[k]) max[k] = c;
            }
        }
        int axis = 0;
        for (int k = 1; k < 3; k++) {
            if (max[k] - min[k] > max[axis] - min[axis]) axis = k;
        }
        final int splitAxis = axis;
        Arrays.sort(order, from, to, (a, b) -> Double.compare(centroids[a * 3 + splitAxis], centroids[b * 3 + splitAxis]));
        int mid = (from + to) / 2;
        splitFaces(order, from, mid, centroids, stamp, localOf);
        splitFaces(order, mid, to, centroids, stamp, localOf);
    }

    private void createChunk(Integer[] order, int from, int to, int[] stamp, int[] localOf) {
        int chunkId = chunks.size();
        int[] tmp = new int[(to - from) * 3];
        int count = 0;
        for (int i = from; i < to; i++) {
            for (int v : faces.get(order[i])) {
                if (stamp[v] != chunkId) {
                    stamp[v] = chunkId;
                    tmp[count++] = v;
                }
            }
        }
        Chunk c = new Chunk();
        c.globalVerts = Arrays.copyOf(tmp, count);
        Arrays.sort(c.globalVerts);
        for (int k = 0; k < count; k++) localOf[c.globalVerts[k]] = k;
        c.localFaces = new int[(to - from) * 9];
        for (int i = from; i < to; i++) {
            int[] t = faces.get(order[i]);
            int base = (i - from) * 9;
            for (int k = 0; k < 3; k++) {
                int local = localOf[t[k]];
                c.localFaces[base + k * 3] = local;
                c.localFaces[base + k * 3 + 1] = local;
                c.localFaces[base + k * 3 + 2] = local;
            }
        }
        chunks.add(c);
    }

    public void rebuildAll() {
        for (Chunk c : chunks) {
            int m = c.globalVerts.length;
            c.points = new float[m * 3];
            c.normals = new float[m * 3];
            float[] tex = new float[m * 2];
            for (int k = 0; k < m; k++) {
                writeVertex(c, k);
                double[] uv = uvs.get(c.globalVerts[k]);
                tex[k * 2] = (float) uv[0];
                tex[k * 2 + 1] = (float) uv[1];
            }
            c.mesh.getPoints().setAll(c.points);
            c.mesh.getNormals().setAll(c.normals);
            c.mesh.getTexCoords().setAll(tex);
            c.mesh.getFaces().setAll(c.localFaces);
            c.mesh.getFaceSmoothingGroups().clear();
            c.dirtyFrom = Integer.MAX_VALUE;
            c.dirtyTo = -1;
        }
    }

    private void writeVertex(Chunk c, int k) {
        int v = c.globalVerts[k];
        Vec3 p = positions.get(v);
        c.points[k * 3] = (float) p.x;
        c.points[k * 3 + 1] = (float) p.y;
        c.points[k * 3 + 2] = (float) p.z;
        vertexNormal(v, normalScratch);
        c.normals[k * 3] = (float) normalScratch[0];
        c.normals[k * 3 + 1] = (float) normalScratch[1];
        c.normals[k * 3 + 2] = (float) normalScratch[2];
    }

    public void markMoved(int vi) {
        extendDirty(vi);
        for (int u : vertexNeighbors[vi]) extendDirty(u);
    }

    public void markAllDirty() {
        for (Chunk c : chunks) {
            c.dirtyFrom = 0;
            c.dirtyTo = c.globalVerts.length - 1;
        }
    }

    private void extendDirty(int vi) {
        int[] ids = vertexChunks[vi];
        int[] locals = vertexLocals[vi];
        for (int j = 0; j < ids.length; j++) {
            Chunk c = chunks.get(ids[j]);
            if (locals[j] < c.dirtyFrom) c.dirtyFrom = locals[j];
            if (locals[j] > c.dirtyTo) c.dirtyTo = locals[j];
        }
    }

    public int flushToGpu() {
        int uploaded = 0;
        for (Chunk c : chunks) {
            if (c.dirtyTo < c.dirtyFrom) continue;
            for (int k = c.dirtyFrom; k <= c.dirtyTo; k++) writeVertex(c, k);
            int start = c.dirtyFrom * 3;
            int length = (c.dirtyTo - c.dirtyFrom + 1) * 3;
            c.mesh.getPoints().set(start, c.points, start, length);
            c.mesh.getNormals().set(start, c.normals, start, length);
            uploaded += c.dirtyTo - c.dirtyFrom + 1;
            c.dirtyFrom = Integer.MAX_VALUE;
            c.dirtyTo = -1;
        }
        return uploaded;
    }

    public void fillTexture(Color color) {
        int[] buf = new int[textureSize * textureSize];
        Arrays.fill(buf, toArgb(color));
        restoreTexturePixels(buf);
    }

    public static int toArgb(Color c) {
        int a = (int) Math.round(c.getOpacity() * 255);
        int r = (int) Math.round(c.getRed() * 255);
        int g = (int) Math.round(c.getGreen() * 255);
        int b = (int) Math.round(c.getBlue() * 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
