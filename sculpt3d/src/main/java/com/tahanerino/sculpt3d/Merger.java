package com.tahanerino.sculpt3d;

import java.util.ArrayList;
import java.util.List;

public final class Merger {

    private static final int MAX_TEXTURE_SIZE = 2048;

    private Merger() {}

    // Pack each source texture into one cell of a k x k atlas and remap UVs into that cell
    public static EditableMesh mergeMeshes(List<EditableMesh> meshes) {
        int n = meshes.size();
        int k = (int) Math.ceil(Math.sqrt(n));
        int sourceSize = meshes.get(0).getTextureSize();
        int size = Math.min(MAX_TEXTURE_SIZE, sourceSize * k);
        int cell = size / k;
        int[] atlas = new int[size * size];

        List<Vec3> positions = new ArrayList<>();
        List<double[]> uvs = new ArrayList<>();
        List<int[]> faces = new ArrayList<>();
        for (int m = 0; m < n; m++) {
            EditableMesh mesh = meshes.get(m);
            int cx = (m % k) * cell, cy = (m / k) * cell;
            copyIntoCell(mesh.snapshotTexturePixels(), mesh.getTextureSize(), atlas, size, cx, cy, cell);

            int offset = positions.size();
            for (int i = 0; i < mesh.vertexCount(); i++) {
                positions.add(mesh.toWorld(mesh.positions.get(i)));
                double[] uv = mesh.uvs.get(i);
                double u = (cx + 1 + uv[0] * (cell - 2)) / size;
                double v = (cy + 1 + uv[1] * (cell - 2)) / size;
                uvs.add(new double[]{u, v});
            }
            for (int[] f : mesh.faces) faces.add(new int[]{f[0] + offset, f[1] + offset, f[2] + offset});
        }

        EditableMesh merged = new EditableMesh(positions, uvs, faces, size);
        merged.restoreTexturePixels(atlas);
        return merged;
    }

    private static void copyIntoCell(int[] src, int srcSize, int[] dst, int dstSize, int cx, int cy, int cell) {
        for (int y = 0; y < cell; y++) {
            int sy = Math.min(srcSize - 1, y * srcSize / cell);
            for (int x = 0; x < cell; x++) {
                int sx = Math.min(srcSize - 1, x * srcSize / cell);
                dst[(cy + y) * dstSize + cx + x] = src[sy * srcSize + sx];
            }
        }
    }

    private static int[] mapLoop(int[] loop, int[] map) {
        List<Integer> mapped = new ArrayList<>();
        for (int vi : loop) {
            int w = map[vi];
            if (mapped.isEmpty() || mapped.get(mapped.size() - 1) != w) mapped.add(w);
        }
        if (mapped.size() > 1 && mapped.get(0).equals(mapped.get(mapped.size() - 1))) mapped.remove(mapped.size() - 1);
        return mapped.size() >= 3 ? mapped.stream().mapToInt(Integer::intValue).toArray() : null;
    }

    public static PolyModel mergePolyModels(List<PolyModel> models) {
        PolyModel merged = new PolyModel();
        for (PolyModel model : models) {
            int[] map = new int[model.vertices.size()];
            for (int i = 0; i < map.length; i++) map[i] = merged.addVertex(model.toWorld(model.vertices.get(i)));
            for (PolyModel.Face face : model.faces) {
                int[] outer = mapLoop(face.outer, map);
                if (outer == null) continue;
                PolyModel.Face copy = new PolyModel.Face(outer);
                for (int[] h : face.holes) {
                    int[] hole = mapLoop(h, map);
                    if (hole != null) copy.holes.add(hole);
                }
                merged.faces.add(copy);
            }
        }
        merged.setFaceColor(models.get(0).getFaceColor());
        merged.rebuild();
        return merged;
    }
}
