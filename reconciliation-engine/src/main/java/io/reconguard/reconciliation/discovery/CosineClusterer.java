package io.reconguard.reconciliation.discovery;

import java.util.ArrayList;
import java.util.List;

/** G4.6: pure DBSCAN over cosine similarity (neighbour = similarity >= minSimilarity). No I/O, unit-testable. */
public final class CosineClusterer {

    private CosineClusterer() {
    }

    /** Returns clusters as sorted index lists; noise points are omitted. A core point has >= minPoints neighbours (self included). */
    public static List<List<Integer>> cluster(List<float[]> vectors, double minSimilarity, int minPoints) {
        int n = vectors.size();
        int[] label = new int[n]; // 0 unvisited, -1 noise, >0 cluster id
        List<List<Integer>> out = new ArrayList<>();
        int next = 0;
        for (int i = 0; i < n; i++) {
            if (label[i] != 0) {
                continue;
            }
            List<Integer> seeds = neighbours(vectors, i, minSimilarity);
            if (seeds.size() < minPoints) {
                label[i] = -1;
                continue;
            }
            int id = ++next;
            List<Integer> members = new ArrayList<>();
            label[i] = id;
            members.add(i);
            for (int s = 0; s < seeds.size(); s++) {
                int q = seeds.get(s);
                if (label[q] == -1) { // border point previously marked noise
                    label[q] = id;
                    members.add(q);
                    continue;
                }
                if (label[q] != 0) {
                    continue;
                }
                label[q] = id;
                members.add(q);
                List<Integer> qn = neighbours(vectors, q, minSimilarity);
                if (qn.size() >= minPoints) {
                    for (int x : qn) {
                        if (!seeds.contains(x)) {
                            seeds.add(x);
                        }
                    }
                }
            }
            members.sort(Integer::compare);
            out.add(members);
        }
        return out;
    }

    public static double cosine(float[] a, float[] b) {
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            na += (double) a[i] * a[i];
            nb += (double) b[i] * b[i];
        }
        return na == 0 || nb == 0 ? 0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    public static float[] centroid(List<float[]> vectors, List<Integer> members) {
        float[] c = new float[vectors.get(members.get(0)).length];
        for (int m : members) {
            float[] v = vectors.get(m);
            for (int i = 0; i < c.length; i++) {
                c[i] += v[i];
            }
        }
        for (int i = 0; i < c.length; i++) {
            c[i] /= members.size();
        }
        return c;
    }

    /** The member whose vector is most similar to the centroid. */
    public static int representative(List<float[]> vectors, List<Integer> members, float[] centroid) {
        int best = members.get(0);
        double bs = -2;
        for (int m : members) {
            double s = cosine(vectors.get(m), centroid);
            if (s > bs) {
                bs = s;
                best = m;
            }
        }
        return best;
    }

    private static List<Integer> neighbours(List<float[]> v, int i, double minSim) {
        List<Integer> r = new ArrayList<>();
        for (int j = 0; j < v.size(); j++) {
            if (cosine(v.get(i), v.get(j)) >= minSim) {
                r.add(j);
            }
        }
        return r;
    }
}
