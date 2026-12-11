package com.tahanerino.sculpt3d;

import javafx.geometry.Point3D;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.paint.Color;
import javafx.scene.transform.Transform;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ObjIO {

    private static final String SIGNATURE = "# Sculpt3D";
    private static final String POLYGON_MARKER = "# sculpt3d:polygon-model";
    private static final String EXACT_FACE = "# sf ";
    private static final int MIN_SCULPTABLE_FACES = 4000;
    private static final int MAX_IMPORT_SUBDIVISIONS = 4;

    private ObjIO() {}

    public static class ImportedObject {
        public final String name;
        public final List<Vec3> positions;
        public final List<double[]> uvs;
        public final List<int[]> faces;
        public int[] texturePixels;
        public Color color;
        public boolean polygonModel;
        public List<PolyModel.Face> polyFaces;

        ImportedObject(String name, List<Vec3> positions, List<double[]> uvs, List<int[]> faces) {
            this.name = name;
            this.positions = positions;
            this.uvs = uvs;
            this.faces = faces;
        }
    }

    public static class ExportObject {
        final String name;
        final double[] positions;
        final double[] uvs;
        final List<int[]> polygons;
        final int[] pixels;
        final int textureSize;
        final Color color;
        final boolean polygonModel;
        List<int[][]> exactFaces;

        ExportObject(String name, double[] positions, double[] uvs, List<int[]> polygons, int[] pixels,
                     int textureSize, Color color, boolean polygonModel) {
            this.name = name;
            this.positions = positions;
            this.uvs = uvs;
            this.polygons = polygons;
            this.pixels = pixels;
            this.textureSize = textureSize;
            this.color = color;
            this.polygonModel = polygonModel;
        }
    }

    private static class Material {
        Color diffuse;
        String diffuseMap;
    }

    private static class ObjectBuilder {
        final String name;
        String material;
        boolean polygonModel;
        final List<int[]> corners = new ArrayList<>();
        final List<int[]> loops = new ArrayList<>();
        final List<List<int[]>> exactFaces = new ArrayList<>();

        ObjectBuilder(String name, String material) {
            this.name = name;
            this.material = material;
        }
    }

    private record WeldKey(long x, long y, long z) {}

    public static List<ImportedObject> read(Path objPath, int textureSize) throws IOException {
        List<double[]> rawPositions = new ArrayList<>();
        List<double[]> rawUvs = new ArrayList<>();
        List<ObjectBuilder> builders = new ArrayList<>();
        Map<String, Material> materials = new HashMap<>();
        Path dir = objPath.toAbsolutePath().getParent();

        boolean writtenBySculpt3D = false;
        boolean sawObjectLine = false;
        String pendingName = stripExtension(objPath.getFileName().toString());
        String currentMaterial = null;
        ObjectBuilder current = null;
        boolean pendingPolygonModel = false;

        try (BufferedReader reader = Files.newBufferedReader(objPath, StandardCharsets.UTF_8)) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                line = line.trim();
                if (lineNumber == 1 && line.startsWith(SIGNATURE)) writtenBySculpt3D = true;
                if (line.equals(POLYGON_MARKER)) pendingPolygonModel = true;
                if (line.startsWith(EXACT_FACE) && current != null) {
                    List<int[]> face = new ArrayList<>();
                    for (String part : line.substring(EXACT_FACE.length()).split("\\|")) {
                        String[] nums = part.trim().split("\\s+");
                        int[] loop = new int[nums.length];
                        for (int k = 0; k < nums.length; k++) loop[k] = resolveIndex(Integer.parseInt(nums[k]), rawPositions.size());
                        face.add(loop);
                    }
                    current.exactFaces.add(face);
                }
                if (line.isEmpty() || line.startsWith("#")) continue;

                String[] tok = line.split("\\s+");
                String rest = line.substring(tok[0].length()).trim();
                try {
                    switch (tok[0]) {
                        // Flip y and z to go from OBJ (y up) to JavaFX (y down)
                        case "v" -> rawPositions.add(new double[]{
                                Double.parseDouble(tok[1]), -Double.parseDouble(tok[2]), -Double.parseDouble(tok[3])});
                        case "vt" -> rawUvs.add(new double[]{
                                Double.parseDouble(tok[1]), tok.length > 2 ? 1.0 - Double.parseDouble(tok[2]) : 0.0});
                        case "o" -> {
                            sawObjectLine = true;
                            if (!rest.isEmpty()) pendingName = rest;
                            current = null;
                            pendingPolygonModel = false;
                        }
                        case "g" -> {
                            if (!sawObjectLine) {
                                if (!rest.isEmpty()) pendingName = rest;
                                current = null;
                            }
                        }
                        case "usemtl" -> {
                            currentMaterial = rest;
                            if (current != null && current.material == null) current.material = rest;
                        }
                        case "mtllib" -> {
                            if (dir != null) readMaterialLibrary(dir.resolve(rest), materials);
                        }
                        case "f" -> {
                            if (current == null) {
                                current = new ObjectBuilder(pendingName, currentMaterial);
                                current.polygonModel = pendingPolygonModel;
                                builders.add(current);
                            }
                            addFace(tok, rawPositions.size(), rawUvs.size(), current);
                        }
                        default -> { }
                    }
                } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
                    throw new IOException("Line " + lineNumber + " is malformed: " + line);
                }
            }
        }

        int[] weldedIndex = weld(rawPositions);
        List<ImportedObject> result = new ArrayList<>();
        for (ObjectBuilder b : builders) {
            ImportedObject obj = b.polygonModel
                    ? buildPolygonModel(b, rawPositions, weldedIndex)
                    : buildObject(b, rawPositions, rawUvs, weldedIndex, !writtenBySculpt3D);
            if (obj == null) continue;
            Material m = b.material == null ? null : materials.get(b.material);
            if (m != null) {
                if (m.diffuseMap != null && dir != null) obj.texturePixels = loadTexture(dir.resolve(m.diffuseMap), textureSize);
                if (obj.texturePixels == null) obj.color = m.diffuse;
            }
            result.add(obj);
        }
        return result;
    }

    private static void addFace(String[] tok, int positionCount, int uvCount, ObjectBuilder target) {
        int m = tok.length - 1;
        if (m < 3) return;
        int[] v = new int[m];
        int[] t = new int[m];
        for (int k = 0; k < m; k++) {
            String[] parts = tok[k + 1].split("/");
            v[k] = resolveIndex(Integer.parseInt(parts[0]), positionCount);
            t[k] = (parts.length > 1 && !parts[1].isEmpty()) ? resolveIndex(Integer.parseInt(parts[1]), uvCount) : -1;
            if (v[k] < 0) return;
        }
        target.loops.add(v);
        for (int k = 1; k + 1 < m; k++) {
            target.corners.add(new int[]{v[0], t[0], v[k], t[k], v[k + 1], t[k + 1]});
        }
    }

    private static int resolveIndex(int index, int count) {
        int i = index > 0 ? index - 1 : count + index;
        return (i >= 0 && i < count) ? i : -1;
    }

    // Merge duplicate positions to keep the mesh closed under sculpting
    private static int[] weld(List<double[]> rawPositions) {
        int[] welded = new int[rawPositions.size()];
        Map<WeldKey, Integer> seen = new HashMap<>();
        for (int i = 0; i < rawPositions.size(); i++) {
            double[] p = rawPositions.get(i);
            WeldKey key = new WeldKey(Math.round(p[0] * 1e6), Math.round(p[1] * 1e6), Math.round(p[2] * 1e6));
            Integer first = seen.putIfAbsent(key, i);
            welded[i] = first == null ? i : first;
        }
        return welded;
    }

    private static ImportedObject buildObject(ObjectBuilder b, List<double[]> rawPositions, List<double[]> rawUvs,
                                              int[] weldedIndex, boolean subdivideIfLowPoly) {
        boolean[] used = new boolean[rawPositions.size()];
        for (int[] c : b.corners) {
            used[weldedIndex[c[0]]] = true;
            used[weldedIndex[c[2]]] = true;
            used[weldedIndex[c[4]]] = true;
        }
        int[] localIndex = new int[rawPositions.size()];
        List<Vec3> positions = new ArrayList<>();
        List<double[]> uvs = new ArrayList<>();
        for (int i = 0; i < rawPositions.size(); i++) {
            if (!used[i]) continue;
            localIndex[i] = positions.size();
            double[] p = rawPositions.get(i);
            positions.add(new Vec3(p[0], p[1], p[2]));
            uvs.add(null);
        }

        List<int[]> faces = new ArrayList<>();
        for (int[] c : b.corners) {
            int[] tri = new int[3];
            for (int k = 0; k < 3; k++) {
                int li = localIndex[weldedIndex[c[k * 2]]];
                int uvIndex = c[k * 2 + 1];
                if (uvs.get(li) == null && uvIndex >= 0) uvs.set(li, rawUvs.get(uvIndex).clone());
                tri[k] = li;
            }
            if (tri[0] != tri[1] && tri[1] != tri[2] && tri[0] != tri[2]) faces.add(tri);
        }
        if (faces.isEmpty()) return null;

        fillMissingUvsWithSphericalProjection(positions, uvs);

        if (subdivideIfLowPoly) {
            int levels = 0;
            long faceCount = faces.size();
            while (faceCount < MIN_SCULPTABLE_FACES && levels < MAX_IMPORT_SUBDIVISIONS) {
                faceCount *= 4;
                levels++;
            }
            if (levels > 0) {
                MeshSubdivider.Result r = MeshSubdivider.subdivide(positions, uvs, faces, levels);
                return new ImportedObject(b.name, new ArrayList<>(r.positions), new ArrayList<>(r.uvs), new ArrayList<>(r.faces));
            }
        }
        return new ImportedObject(b.name, positions, uvs, faces);
    }

    private static ImportedObject buildPolygonModel(ObjectBuilder b, List<double[]> rawPositions, int[] weldedIndex) {
        int[] localIndex = new int[rawPositions.size()];
        java.util.Arrays.fill(localIndex, -1);
        List<Vec3> positions = new ArrayList<>();
        List<List<int[]>> source = new ArrayList<>(b.exactFaces);
        if (source.isEmpty()) for (int[] raw : b.loops) source.add(List.of(raw));
        List<PolyModel.Face> faces = new ArrayList<>();
        List<int[]> outers = new ArrayList<>();
        for (List<int[]> rawFace : source) {
            PolyModel.Face face = null;
            for (int[] raw : rawFace) {
                List<Integer> loop = new ArrayList<>();
                for (int r : raw) {
                    if (r < 0) continue;
                    int w = weldedIndex[r];
                    if (localIndex[w] < 0) {
                        localIndex[w] = positions.size();
                        double[] p = rawPositions.get(w);
                        positions.add(new Vec3(p[0], p[1], p[2]));
                    }
                    int li = localIndex[w];
                    if (loop.isEmpty() || loop.get(loop.size() - 1) != li) loop.add(li);
                }
                if (loop.size() > 1 && loop.get(0).equals(loop.get(loop.size() - 1))) loop.remove(loop.size() - 1);
                if (loop.size() < 3) continue;
                int[] arr = loop.stream().mapToInt(Integer::intValue).toArray();
                if (face == null) face = new PolyModel.Face(arr);
                else face.holes.add(arr);
            }
            if (face != null) {
                faces.add(face);
                outers.add(face.outer);
            }
        }
        if (faces.isEmpty()) return null;
        ImportedObject obj = new ImportedObject(b.name, positions, null, outers);
        obj.polygonModel = true;
        obj.polyFaces = faces;
        return obj;
    }

    private static void fillMissingUvsWithSphericalProjection(List<Vec3> positions, List<double[]> uvs) {
        double cx = 0, cy = 0, cz = 0;
        for (Vec3 p : positions) {
            cx += p.x;
            cy += p.y;
            cz += p.z;
        }
        int n = positions.size();
        cx /= n;
        cy /= n;
        cz /= n;
        for (int i = 0; i < n; i++) {
            if (uvs.get(i) != null) continue;
            Vec3 p = positions.get(i);
            double dx = p.x - cx, dy = p.y - cy, dz = p.z - cz;
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double u = 0.5 + Math.atan2(dz, dx) / (2 * Math.PI);
            double v = len < 1e-12 ? 0.5 : 0.5 - Math.asin(Math.max(-1, Math.min(1, -dy / len))) / Math.PI;
            uvs.set(i, new double[]{u, v});
        }
    }

    private static void readMaterialLibrary(Path mtlPath, Map<String, Material> materials) {
        if (!Files.isRegularFile(mtlPath)) return;
        try (BufferedReader reader = Files.newBufferedReader(mtlPath, StandardCharsets.UTF_8)) {
            Material current = null;
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] tok = line.split("\\s+");
                String rest = line.substring(tok[0].length()).trim();
                switch (tok[0]) {
                    case "newmtl" -> {
                        current = new Material();
                        materials.put(rest, current);
                    }
                    case "Kd" -> {
                        if (current != null && tok.length >= 4) {
                            current.diffuse = Color.color(clamp01(Double.parseDouble(tok[1])),
                                    clamp01(Double.parseDouble(tok[2])), clamp01(Double.parseDouble(tok[3])));
                        }
                    }
                    case "map_Kd" -> {
                        if (current != null && !rest.isEmpty()) {
                            current.diffuseMap = rest.startsWith("-") ? tok[tok.length - 1] : rest;
                        }
                    }
                    default -> { }
                }
            }
        } catch (IOException | NumberFormatException e) {
            materials.clear();
        }
    }

    private static int[] loadTexture(Path imagePath, int textureSize) {
        if (!Files.isRegularFile(imagePath)) return null;
        Image img = new Image(imagePath.toUri().toString(), textureSize, textureSize, false, true);
        if (img.isError() || img.getPixelReader() == null) return null;
        int[] pixels = new int[textureSize * textureSize];
        img.getPixelReader().getPixels(0, 0, textureSize, textureSize, PixelFormat.getIntArgbInstance(), pixels, 0, textureSize);
        return pixels;
    }

    public static ExportObject capture(EditableMesh mesh) {
        Transform toWorld = mesh.getNode().getLocalToParentTransform();
        int n = mesh.vertexCount();
        double[] positions = new double[n * 3];
        double[] uvs = new double[n * 2];
        for (int i = 0; i < n; i++) {
            Vec3 p = mesh.positions.get(i);
            Point3D w = toWorld.transform(p.x, p.y, p.z);
            positions[i * 3] = w.getX();
            positions[i * 3 + 1] = -w.getY();
            positions[i * 3 + 2] = -w.getZ();
            double[] uv = mesh.uvs.get(i);
            uvs[i * 2] = uv[0];
            uvs[i * 2 + 1] = 1.0 - uv[1];
        }
        List<int[]> faces = new ArrayList<>();
        for (int[] f : mesh.faces) faces.add(f.clone());
        return new ExportObject(mesh.label, positions, uvs, faces, mesh.snapshotTexturePixels(), mesh.getTextureSize(), null, false);
    }

    public static ExportObject capture(PolyModel model) {
        int n = model.vertices.size();
        double[] positions = new double[n * 3];
        for (int i = 0; i < n; i++) {
            Vec3 w = model.toWorld(model.vertices.get(i));
            positions[i * 3] = w.x;
            positions[i * 3 + 1] = -w.y;
            positions[i * 3 + 2] = -w.z;
        }
        List<int[]> polygons = new ArrayList<>();
        List<int[][]> exact = new ArrayList<>();
        for (PolyModel.Face face : model.faces) {
            exact.add(face.loops().toArray(new int[0][]));
            if (face.holes.isEmpty()) {
                polygons.add(face.outer.clone());
            } else {
                List<int[]> tris = model.triangulateFace(face);
                if (tris != null) polygons.addAll(tris);
            }
        }
        ExportObject out = new ExportObject(model.label, positions, null, polygons, null, 0, model.getFaceColor(), true);
        out.exactFaces = exact;
        return out;
    }

    public static void write(Path objPath, List<ExportObject> objects) throws IOException {
        Path dir = objPath.toAbsolutePath().getParent();
        String base = stripExtension(objPath.getFileName().toString());
        String mtlName = base + ".mtl";

        try (BufferedWriter w = Files.newBufferedWriter(objPath, StandardCharsets.UTF_8)) {
            w.write(SIGNATURE + " export\n");
            w.write("mtllib " + mtlName + "\n");
            int offset = 0;
            for (int k = 0; k < objects.size(); k++) {
                ExportObject o = objects.get(k);
                int n = o.positions.length / 3;
                w.write("o " + o.name + "\n");
                if (o.polygonModel) w.write(POLYGON_MARKER + "\n");
                for (int i = 0; i < n; i++) {
                    w.write(String.format(Locale.ROOT, "v %.6f %.6f %.6f%n",
                            o.positions[i * 3], o.positions[i * 3 + 1], o.positions[i * 3 + 2]));
                }
                if (o.uvs != null) {
                    for (int i = 0; i < n; i++) {
                        w.write(String.format(Locale.ROOT, "vt %.6f %.6f%n", o.uvs[i * 2], o.uvs[i * 2 + 1]));
                    }
                }
                w.write("usemtl material_" + k + "\n");
                for (int[] loop : o.polygons) {
                    StringBuilder line = new StringBuilder("f");
                    for (int vi : loop) {
                        int idx = vi + offset + 1;
                        line.append(' ').append(idx);
                        if (o.uvs != null) line.append('/').append(idx);
                    }
                    w.write(line.append('\n').toString());
                }
                if (o.exactFaces != null) {
                    for (int[][] face : o.exactFaces) {
                        StringBuilder line = new StringBuilder(EXACT_FACE);
                        for (int li = 0; li < face.length; li++) {
                            if (li > 0) line.append("| ");
                            for (int vi : face[li]) line.append(vi + offset + 1).append(' ');
                        }
                        w.write(line.toString().trim() + "\n");
                    }
                }
                offset += n;
            }
        }

        try (BufferedWriter w = Files.newBufferedWriter(dir.resolve(mtlName), StandardCharsets.UTF_8)) {
            for (int k = 0; k < objects.size(); k++) {
                ExportObject o = objects.get(k);
                w.write("newmtl material_" + k + "\n");
                if (o.pixels != null) {
                    w.write("Kd 1.000000 1.000000 1.000000\n");
                    w.write("map_Kd " + base + "_" + k + ".png\n\n");
                } else {
                    w.write(String.format(Locale.ROOT, "Kd %.6f %.6f %.6f%n%n", o.color.getRed(), o.color.getGreen(), o.color.getBlue()));
                }
            }
        }

        for (int k = 0; k < objects.size(); k++) {
            ExportObject o = objects.get(k);
            if (o.pixels == null) continue;
            BufferedImage img = new BufferedImage(o.textureSize, o.textureSize, BufferedImage.TYPE_INT_ARGB);
            img.setRGB(0, 0, o.textureSize, o.textureSize, o.pixels, 0, o.textureSize);
            ImageIO.write(img, "png", dir.resolve(base + "_" + k + ".png").toFile());
        }
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static double clamp01(double x) {
        return Math.max(0, Math.min(1, x));
    }
}
