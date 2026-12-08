package com.tahanerino.sculpt3d;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class Triangulator {

    public static List<int[]> triangulate(List<double[]> points2d) {
        List<Integer> loop = new ArrayList<>();
        for (int i = 0; i < points2d.size(); i++) loop.add(i);
        return triangulate(points2d, loop);
    }

    public static List<int[]> triangulate(List<double[]> pts, List<Integer> loop) {
        List<int[]> result = new ArrayList<>();
        if (loop.size() < 3) return result;
        List<Integer> idx = new ArrayList<>(loop);
        // Reverse to CCW order, required by ear clipping
        if (signedArea(pts, idx) < 0) Collections.reverse(idx);

        int guard = 0;
        int maxIterations = idx.size() * idx.size() + 8;
        while (idx.size() > 3 && guard++ < maxIterations) {
            int m = idx.size();
            boolean clipped = false;
            for (int i = 0; i < m; i++) {
                int prev = idx.get((i - 1 + m) % m), curr = idx.get(i), next = idx.get((i + 1) % m);
                if (cross(pts.get(prev), pts.get(curr), pts.get(next)) <= 1e-12) continue;
                if (anyPointInside(pts, idx, prev, curr, next)) continue;
                result.add(new int[]{prev, curr, next});
                idx.remove(i);
                clipped = true;
                break;
            }
            if (clipped) continue;
            // Drop a collinear or spike vertex when no ear is left, instead of giving up
            int degenerate = -1;
            for (int i = 0; i < m && degenerate < 0; i++) {
                double c = cross(pts.get(idx.get((i - 1 + m) % m)), pts.get(idx.get(i)), pts.get(idx.get((i + 1) % m)));
                if (Math.abs(c) <= 1e-12) degenerate = i;
            }
            if (degenerate < 0) break;
            idx.remove(degenerate);
        }
        if (idx.size() == 3) result.add(new int[]{idx.get(0), idx.get(1), idx.get(2)});
        return result;
    }

    public static List<Integer> bridgeHoles(List<double[]> pts, List<Integer> outer, List<List<Integer>> holes) {
        List<Integer> combined = new ArrayList<>(outer);
        if (signedArea(pts, combined) < 0) Collections.reverse(combined);
        List<List<Integer>> remaining = new ArrayList<>();
        for (List<Integer> h : holes) {
            List<Integer> copy = new ArrayList<>(h);
            if (signedArea(pts, copy) > 0) Collections.reverse(copy);
            remaining.add(copy);
        }
        remaining.sort((a, b) -> Double.compare(maxX(pts, b), maxX(pts, a)));

        while (!remaining.isEmpty()) {
            List<Integer> hole = remaining.remove(0);
            int bestH = -1, bestC = -1;
            double bestDist = Double.MAX_VALUE;
            for (int hi = 0; hi < hole.size(); hi++) {
                double[] m = pts.get(hole.get(hi));
                for (int ci = 0; ci < combined.size(); ci++) {
                    double[] p = pts.get(combined.get(ci));
                    double d = (m[0] - p[0]) * (m[0] - p[0]) + (m[1] - p[1]) * (m[1] - p[1]);
                    if (d >= bestDist) continue;
                    if (!segmentClear(pts, m, p, combined, hole, remaining)) continue;
                    double[] mid = {(m[0] + p[0]) / 2, (m[1] + p[1]) / 2};
                    if (!inside(pts, combined, mid) || inside(pts, hole, mid)) continue;
                    boolean inOther = false;
                    for (List<Integer> other : remaining) inOther |= inside(pts, other, mid);
                    if (inOther) continue;
                    bestDist = d;
                    bestH = hi;
                    bestC = ci;
                }
            }
            if (bestH < 0) return null;
            List<Integer> spliced = new ArrayList<>(combined.subList(0, bestC + 1));
            for (int k = 0; k <= hole.size(); k++) spliced.add(hole.get((bestH + k) % hole.size()));
            spliced.addAll(combined.subList(bestC, combined.size()));
            combined = spliced;
        }
        return combined;
    }

    private static boolean segmentClear(List<double[]> pts, double[] a, double[] b, List<Integer> combined,
                                        List<Integer> hole, List<List<Integer>> others) {
        List<List<Integer>> loops = new ArrayList<>(others);
        loops.add(combined);
        loops.add(hole);
        for (List<Integer> loop : loops) {
            for (int i = 0; i < loop.size(); i++) {
                double[] p = pts.get(loop.get(i)), q = pts.get(loop.get((i + 1) % loop.size()));
                if (same(p, a) || same(p, b) || same(q, a) || same(q, b)) continue;
                if (properIntersect(a, b, p, q)) return false;
            }
        }
        return true;
    }

    public static boolean properIntersect(double[] a, double[] b, double[] c, double[] d) {
        double d1 = cross(c, d, a), d2 = cross(c, d, b), d3 = cross(a, b, c), d4 = cross(a, b, d);
        return ((d1 > 1e-12 && d2 < -1e-12) || (d1 < -1e-12 && d2 > 1e-12))
                && ((d3 > 1e-12 && d4 < -1e-12) || (d3 < -1e-12 && d4 > 1e-12));
    }

    public static boolean inside(List<double[]> pts, List<Integer> loop, double[] p) {
        boolean in = false;
        int m = loop.size();
        for (int i = 0, j = m - 1; i < m; j = i++) {
            double[] a = pts.get(loop.get(i)), b = pts.get(loop.get(j));
            if ((a[1] > p[1]) != (b[1] > p[1]) && p[0] < (b[0] - a[0]) * (p[1] - a[1]) / (b[1] - a[1]) + a[0]) in = !in;
        }
        return in;
    }

    public static double signedArea(List<double[]> pts, List<Integer> idx) {
        double area = 0;
        int m = idx.size();
        for (int i = 0; i < m; i++) {
            double[] a = pts.get(idx.get(i));
            double[] b = pts.get(idx.get((i + 1) % m));
            area += a[0] * b[1] - b[0] * a[1];
        }
        return area / 2.0;
    }

    private static double maxX(List<double[]> pts, List<Integer> loop) {
        double best = -Double.MAX_VALUE;
        for (int i : loop) best = Math.max(best, pts.get(i)[0]);
        return best;
    }

    private static boolean same(double[] a, double[] b) {
        return Math.abs(a[0] - b[0]) < 1e-12 && Math.abs(a[1] - b[1]) < 1e-12;
    }

    private static boolean anyPointInside(List<double[]> pts, List<Integer> idx, int a, int b, int c) {
        double[] pa = pts.get(a), pb = pts.get(b), pc = pts.get(c);
        for (int candidate : idx) {
            if (candidate == a || candidate == b || candidate == c) continue;
            double[] p = pts.get(candidate);
            if (same(p, pa) || same(p, pb) || same(p, pc)) continue;
            if (pointInTriangle(p, pa, pb, pc)) return true;
        }
        return false;
    }

    private static boolean pointInTriangle(double[] p, double[] a, double[] b, double[] c) {
        double d1 = cross(p, a, b);
        double d2 = cross(p, b, c);
        double d3 = cross(p, c, a);
        boolean hasNeg = (d1 < 0) || (d2 < 0) || (d3 < 0);
        boolean hasPos = (d1 > 0) || (d2 > 0) || (d3 > 0);
        return !(hasNeg && hasPos);
    }

    public static double cross(double[] a, double[] b, double[] c) {
        return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
    }
}
