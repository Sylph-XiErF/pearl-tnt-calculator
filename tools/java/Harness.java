import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public class Harness {
    static final float EXPLOSION_POWER = 4.0F;
    static final float EXPLOSION_RADIUS = EXPLOSION_POWER * 2.0F;
    static final float SEEN_PERCENT = 1.0F;
    static final float PEARL_HITBOX_HEIGHT = 0.25F;
    static final float PEARL_EYE_HEIGHT = PEARL_HITBOX_HEIGHT * 0.85F;
    static final float TNT_EXPLOSION_Y_OFFSET = 0.06125F;
    static final double PIXEL_SIZE = 1.0D / 16.0D;
    static final double GRAVITY_D = 0.03D;
    static final float GRAVITY_F = 0.03F;
    static final double TARGET_TNT_XZ = 0.009999990463256836D;
    // ================= 搜索引擎 =================
    static class SearchEngine {
        final double floorY, pearlY, pearlV, destTntY, errorValue;
        final int targetTntCount;
        final int minXz, maxXz, maxY, maxCount, cpuThreads, outputCount;
        final double minKinetic, maxKinetic;
        final boolean requireSameYOffset, deduplicate, excludeOffsets, allowNegativeY, singleGroupOnly;
        final int startTick, endTick, versionIndex;
        ProgressListener progressListener;
        StopChecker stopChecker;
        ResultConsumer resultConsumer;

        interface ProgressListener {
            void onProgress(int percent);
        }

        interface StopChecker {
            boolean isStopRequested();
        }

        interface ResultConsumer {
            void accept(SearchResult r);
        }

        SearchEngine(double floorY, double pearlY, double pearlV,
                double destTntY, double errorValue, int targetTntCount,
                int minXz, int maxXz, int maxY, int maxCount,
                int cpuThreads, int outputCount,
                double minKinetic, double maxKinetic,
                boolean requireSameYOffset, boolean deduplicate, boolean excludeOffsets,
                boolean allowNegativeY, boolean singleGroupOnly,
                int startTick, int endTick, int versionIndex) {
            this.floorY = floorY;
            this.pearlY = pearlY;
            this.pearlV = pearlV;
            this.destTntY = destTntY;
            this.errorValue = errorValue;
            this.targetTntCount = targetTntCount;
            this.minXz = minXz;
            this.maxXz = maxXz;
            this.maxY = maxY;
            this.maxCount = maxCount;
            this.cpuThreads = cpuThreads;
            this.outputCount = outputCount;
            this.minKinetic = minKinetic;
            this.maxKinetic = maxKinetic;
            this.requireSameYOffset = requireSameYOffset;
            this.deduplicate = deduplicate;
            this.excludeOffsets = excludeOffsets;
            this.allowNegativeY = allowNegativeY;
            this.singleGroupOnly = singleGroupOnly;
            this.startTick = startTick;
            this.endTick = endTick;
            this.versionIndex = versionIndex;
        }

        void setProgressListener(ProgressListener listener) {
            this.progressListener = listener;
        }

        void setStopChecker(StopChecker checker) {
            this.stopChecker = checker;
        }

        void setResultConsumer(ResultConsumer consumer) {
            this.resultConsumer = consumer;
        }

        static double[] nextTick(double y, double v, int version) {
            double newY, newV;
            if (version == 0) {
                newY = y + v;
                newV = v * 0.99F - GRAVITY_F;
            } else if (version == 1) {
                newY = y + v;
                newV = v * 0.99F - GRAVITY_D;
            } else {
                newV = (v - GRAVITY_D) * 0.99F;
                newY = y + newV;
            }
            return new double[] { newY, newV };
        }

        void search() throws Exception {
            double flatPearlY = destTntY + TNT_EXPLOSION_Y_OFFSET - PEARL_EYE_HEIGHT + errorValue;
            Map<Integer, double[]> trajectory = new HashMap<>();
            double y = pearlY, v = pearlV;
            for (int t = 0; t <= endTick; t++) {
                if (t >= startTick)
                    trajectory.put(t, new double[] { y, v });
                double[] next = nextTick(y, v, versionIndex);
                y = next[0];
                v = next[1];
            }

            int totalTicks = endTick - startTick + 1;
            ExecutorService executor = Executors.newFixedThreadPool(cpuThreads);
            CompletionService<Void> completionService = new ExecutorCompletionService<>(executor);
            AtomicInteger completed = new AtomicInteger(0);

            for (int tick = startTick; tick <= endTick; tick++) {
                final int currentTick = tick;
                final double[] state = trajectory.get(tick);
                if (state == null)
                    continue;
                completionService.submit(() -> {
                    if (stopChecker.isStopRequested())
                        return null;
                    searchForTick(currentTick, state[0], state[1], flatPearlY);
                    int done = completed.incrementAndGet();
                    if (progressListener != null)
                        progressListener.onProgress(done * 100 / totalTicks);
                    return null;
                });
            }

            for (int i = 0; i < totalTicks; i++) {
                if (stopChecker.isStopRequested())
                    break;
                completionService.take().get();
            }
            executor.shutdownNow();
        }

        void searchForTick(int blastTick, double pearlYBefore, double pearlVBefore, double flatPearlY) {
            Map<Integer, List<double[]>> candidatesByY = new HashMap<>();
            List<double[]> allCandidates = new ArrayList<>();
            double[] zeroCandidate = new double[] { 0.0, 0, 0, 0, 0 };
            allCandidates.add(zeroCandidate);

            for (int x = minXz; x <= maxXz; x++) {
                for (int z = minXz; z <= maxXz; z++) {
                    if (stopChecker.isStopRequested())
                        return;
                    if (excludeOffsets && (isOffsetExcluded(x) || isOffsetExcluded(z)))
                        continue;
                    int[] yRange = getValidYRange(x, z, pearlYBefore);
                    if (yRange == null)
                        continue;
                    for (int yOff = yRange[0]; yOff <= yRange[1]; yOff++) {
                        double delta = getSingleDeltaVY(floorY, pearlYBefore, 1, x, yOff, z);
                        if (delta == 0)
                            continue;
                        boolean keep = requireSameYOffset ? delta > 0 : (allowNegativeY ? true : delta > 0);
                        if (!keep)
                            continue;
                        for (int c = 2; c <= maxCount; c += 2) {
                            double[] cand = new double[] { delta * c, x, yOff, z, c };
                            allCandidates.add(cand);
                            candidatesByY.computeIfAbsent(yOff, k -> new ArrayList<>()).add(cand);
                        }
                    }
                }
            }

            allCandidates.sort(Comparator.comparingDouble(a -> a[0]));
            for (List<double[]> list : candidatesByY.values())
                list.sort(Comparator.comparingDouble(a -> a[0]));

            double minTotalDelta = (allowNegativeY && !requireSameYOffset) ? -3.0 : 0.0;
            double bestTotalDelta = minTotalDelta;
            double bestEstimateDist = Double.MAX_VALUE;
            for (double td = minTotalDelta; td <= 3.0; td += 0.05) {
                SimResult sim = simulate(pearlYBefore, pearlVBefore + td, flatPearlY);
                if (sim.distance < bestEstimateDist) {
                    bestEstimateDist = sim.distance;
                    bestTotalDelta = td;
                }
            }
            double fineStart = Math.max(minTotalDelta, bestTotalDelta - 0.05);
            double fineEnd = Math.min(3.0, bestTotalDelta + 0.05);
            for (double td = fineStart; td <= fineEnd; td += 0.001) {
                SimResult sim = simulate(pearlYBefore, pearlVBefore + td, flatPearlY);
                if (sim.distance < bestEstimateDist) {
                    bestEstimateDist = sim.distance;
                    bestTotalDelta = td;
                }
            }

            Set<Long> testedPairs = deduplicate ? new HashSet<>() : null;

            for (double[] c1 : allCandidates) {
                if (stopChecker.isStopRequested())
                    return;
                if (c1[4] > 0)
                    testCombination(c1, zeroCandidate, blastTick, pearlYBefore, pearlVBefore, flatPearlY, testedPairs);

                List<double[]> searchList = (requireSameYOffset && c1[4] > 0) ? candidatesByY.get((int) c1[2])
                        : allCandidates;
                if (searchList == null)
                    continue;

                double targetV2 = bestTotalDelta - c1[0];
                int idx = Collections.binarySearch(searchList, new double[] { targetV2, 0, 0, 0, 0 },
                        Comparator.comparingDouble(a -> a[0]));
                if (idx < 0)
                    idx = -idx - 1;
                int start = Math.max(0, idx - 3);
                int end = Math.min(searchList.size() - 1, idx + 3);

                for (int j = start; j <= end; j++) {
                    double[] c2 = searchList.get(j);
                    if (c2[4] == 0)
                        continue;
                    if (requireSameYOffset && c1[4] > 0 && c2[2] != c1[2])
                        continue;
                    testCombination(c1, c2, blastTick, pearlYBefore, pearlVBefore, flatPearlY, testedPairs);
                }
            }
        }

        void testCombination(double[] c1, double[] c2, int blastTick, double pearlYBefore,
                double pearlVBefore, double flatPearlY, Set<Long> testedPairs) {
            if (stopChecker.isStopRequested())
                return;
            if (singleGroupOnly && c1[4] > 0 && c2[4] > 0)
                return;

            double totalDelta = c1[0] + c2[0];
            if (totalDelta == 0)
                return;
            double v0 = pearlVBefore + totalDelta;
            if ((!allowNegativeY || requireSameYOffset) && v0 <= 0)
                return;

            SimResult sim = simulate(pearlYBefore, v0, flatPearlY);
            if (sim.distance == Double.MAX_VALUE)
                return;

            double targetTntDeltaV = calculateTargetTntDeltaV(sim.y);
            SearchResult r = new SearchResult(blastTick,
                    (int) c1[1], (int) c1[2], (int) c1[3], (int) c1[4],
                    (int) c2[1], (int) c2[2], (int) c2[3], (int) c2[4],
                    totalDelta, pearlYBefore, pearlVBefore, pearlYBefore, v0,
                    sim.afterTick, sim.y, sim.v, sim.distance, targetTntDeltaV);

            if (deduplicate && testedPairs != null) {
                long pairId = getPairId((int) c1[1], (int) c1[2], (int) c1[3], (int) c1[4],
                        (int) c2[1], (int) c2[2], (int) c2[3], (int) c2[4]);
                if (!testedPairs.add(pairId))
                    return;
            }
            if (resultConsumer != null)
                resultConsumer.accept(r);
        }

        long getPairId(int x1, int y1, int z1, int c1, int x2, int y2, int z2, int c2) {
            if (x1 > x2 || (x1 == x2 && y1 > y2) || (x1 == x2 && y1 == y2 && z1 > z2) ||
                    (x1 == x2 && y1 == y2 && z1 == z2 && c1 > c2)) {
                int tmp;
                tmp = x1;
                x1 = x2;
                x2 = tmp;
                tmp = y1;
                y1 = y2;
                y2 = tmp;
                tmp = z1;
                z1 = z2;
                z2 = tmp;
                tmp = c1;
                c1 = c2;
                c2 = tmp;
            }
            // 组合为 long 键（假设偏移和数量不超过 255）
            long key = 0;
            key = (key << 8) | x1;
            key = (key << 8) | y1;
            key = (key << 8) | z1;
            key = (key << 8) | c1;
            key = (key << 8) | x2;
            key = (key << 8) | y2;
            key = (key << 8) | z2;
            key = (key << 8) | c2;
            return key;
        }

        boolean isOffsetExcluded(int offset) {
            int value = offset;
            while (value > 0)
                value -= 16;
            return value == -1 || value == -2 || value == -6;
        }

        double calculateTargetTntDeltaV(double pearlY) {
            if (targetTntCount <= 0)
                return 0.0D;
            double tntBottomX = TARGET_TNT_XZ, tntBottomZ = TARGET_TNT_XZ;
            double tntBottomY = destTntY, tntExplosionY = tntBottomY + TNT_EXPLOSION_Y_OFFSET;
            double singleDelta = calculateDeltaVY(tntBottomX, tntExplosionY, tntBottomZ, 0.0D, pearlY, 0.0D);
            return singleDelta * targetTntCount;
        }

        int[] getValidYRange(int xOffset, int zOffset, double pearlY) {
            double tntBottomX = xOffset * PIXEL_SIZE - 0.49F;
            double tntBottomZ = zOffset * PIXEL_SIZE - 0.49F;
            double dx = -tntBottomX, dz = -tntBottomZ;
            double horizontalSq = dx * dx + dz * dz;
            if (horizontalSq >= 64.0)
                return null;

            double maxDyAbs = Math.sqrt(64.0 - horizontalSq);
            double C = floorY + TNT_EXPLOSION_Y_OFFSET;
            double diff = pearlY - C;
            double minYDouble = (diff - maxDyAbs) / PIXEL_SIZE;
            double maxYDouble = (diff + maxDyAbs) / PIXEL_SIZE;

            int minY = Math.max(0, (int) Math.ceil(minYDouble));
            int yMaxLimit = Math.min(this.maxY, (int) Math.floor(maxYDouble));
            if (minY > yMaxLimit)
                return null;
            return new int[] { minY, yMaxLimit };
        }

        double getSingleDeltaVY(double floorY, double pearlY, int sign, int xOffset, int yOffset, int zOffset) {
            double tntBottomX = sign * (xOffset * PIXEL_SIZE - 0.49F);
            double tntBottomZ = sign * (zOffset * PIXEL_SIZE - 0.49F);
            double tntBottomY = floorY + yOffset * PIXEL_SIZE;
            double tntExplosionY = tntBottomY + TNT_EXPLOSION_Y_OFFSET;
            return calculateDeltaVY(tntBottomX, tntExplosionY, tntBottomZ, 0.0D, pearlY, 0.0D);
        }

        double calculateDeltaVY(double tntX, double tntY, double tntZ,
                double pearlX, double pearlY, double pearlZ) {
            double dx = pearlX - tntX;
            double dyBottom = pearlY - tntY;
            double dz = pearlZ - tntZ;
            double bottomDistance = Math.sqrt(dx * dx + dyBottom * dyBottom + dz * dz);
            if (bottomDistance >= EXPLOSION_RADIUS)
                return 0.0D;
            double dyEye = pearlY + PEARL_EYE_HEIGHT - tntY;
            double eyeDistance = Math.sqrt(dx * dx + dyEye * dyEye + dz * dz);
            double attenuation = 1.0D - bottomDistance / EXPLOSION_RADIUS;
            double dirY = dyEye / eyeDistance;
            return attenuation * SEEN_PERCENT * dirY;
        }

        SimResult simulate(double y0, double v0, double flatY) {
            double bestDistance = Double.MAX_VALUE, bestY = y0, bestV = v0;
            int bestAfterTick = 0;
            if (v0 >= minKinetic && v0 <= maxKinetic)
                bestDistance = Math.abs(y0 - flatY);

            double yNow = y0, vNow = v0;
            for (int tick = 1; tick <= 120; tick++) {
                double[] next = nextTick(yNow, vNow, versionIndex);
                yNow = next[0];
                vNow = next[1];
                if (vNow >= minKinetic && vNow <= maxKinetic) {
                    double dist = Math.abs(yNow - flatY);
                    if (dist < bestDistance) {
                        bestDistance = dist;
                        bestY = yNow;
                        bestV = vNow;
                        bestAfterTick = tick;
                    }
                }
                if (vNow < 0 && !allowNegativeY)
                    break;
            }
            return new SimResult(bestDistance, bestY, bestV, bestAfterTick);
        }
    }

    // ================= 数据类 =================
    static class SimResult {
        double distance, y, v;
        int afterTick;

        SimResult(double distance, double y, double v, int afterTick) {
            this.distance = distance;
            this.y = y;
            this.v = v;
            this.afterTick = afterTick;
        }
    }

    static class SearchResult {
        int blastTick;
        int x1, y1, z1, c1, x2, y2, z2, c2;
        double totalDelta, yBefore, vBefore, yAfter0, vAfter0;
        int bestAfterTick;
        double bestY, bestV, distanceToFlat, targetTntDeltaV;

        SearchResult(int blastTick, int x1, int y1, int z1, int c1,
                int x2, int y2, int z2, int c2, double totalDelta,
                double yBefore, double vBefore, double yAfter0, double vAfter0,
                int bestAfterTick, double bestY, double bestV, double distanceToFlat,
                double targetTntDeltaV) {
            this.blastTick = blastTick;
            this.x1 = x1;
            this.y1 = y1;
            this.z1 = z1;
            this.c1 = c1;
            this.x2 = x2;
            this.y2 = y2;
            this.z2 = z2;
            this.c2 = c2;
            this.totalDelta = totalDelta;
            this.yBefore = yBefore;
            this.vBefore = vBefore;
            this.yAfter0 = yAfter0;
            this.vAfter0 = vAfter0;
            this.bestAfterTick = bestAfterTick;
            this.bestY = bestY;
            this.bestV = bestV;
            this.distanceToFlat = distanceToFlat;
            this.targetTntDeltaV = targetTntDeltaV;
        }

        double getDistanceToFlat() {
            return distanceToFlat;
        }

        double getKineticEnergy() {
            return bestV;
        }

        // 返回 long 键用于高效去重
        long canonicalKeyLong() {
            int x1n = Math.min(x1, z1), z1n = Math.max(x1, z1);
            int x2n = Math.min(x2, z2), z2n = Math.max(x2, z2);
            long key = blastTick;
            key = (key << 8) | x1n;
            key = (key << 8) | y1;
            key = (key << 8) | z1n;
            key = (key << 8) | c1;
            key = (key << 8) | x2n;
            key = (key << 8) | y2;
            key = (key << 8) | z2n;
            key = (key << 8) | c2;
            return key;
        }

        @Override
        public String toString() {
            return String.format(
                    "爆炸tick=%d%n第一组: off(%d,%d,%d)x%d%n第二组: off(%d,%d,%d)x%d%n" +
                            "总增量=%.16f%n爆炸前: y=%.16f, v=%.16f%n爆炸后0: y=%.16f, v=%.16f%n" +
                            "最接近平射点: afterTick=%d, y=%.16f, v=%.16f, dist=%.16f%n目标TNT Y轴增量=%.16f",
                    blastTick, x1, y1, z1, c1, x2, y2, z2, c2, totalDelta,
                    yBefore, vBefore, yAfter0, vAfter0, bestAfterTick, bestY, bestV, distanceToFlat, targetTntDeltaV);
        }
    }


    public static void main(String[] argv) {
        double floorY = 0, pearlY = 95, pearlV = 1, destY = 250, err = 0, mink = 0, maxk = 1;
        int tc = 0, t0 = 3, t1 = 58, minxz = 21, maxxz = 64, maxy = 16, maxcnt = 16, out = 10;
        boolean sameY = true, dedup = true, excl = true, negy = false, dbl = false;
        int ver = 2, thr = 1;
        for (String kv : argv) {
            String[] p = kv.split("=", 2);
            if (p.length < 2) continue;
            String k = p[0], v = p[1];
            switch (k) {
                case "mode": dbl = v.equals("double"); break;
                case "same_y": sameY = v.equals("1") || v.equals("true"); break;
                case "ver": ver = Integer.parseInt(v); break;
                case "floor": floorY = Double.parseDouble(v); break;
                case "pearlY": pearlY = Double.parseDouble(v); break;
                case "pearlV": pearlV = Double.parseDouble(v); break;
                case "destY": destY = Double.parseDouble(v); break;
                case "err": err = Double.parseDouble(v); break;
                case "tc": tc = Integer.parseInt(v); break;
                case "t0": t0 = Integer.parseInt(v); break;
                case "t1": t1 = Integer.parseInt(v); break;
                case "minxz": minxz = Integer.parseInt(v); break;
                case "maxxz": maxxz = Integer.parseInt(v); break;
                case "maxy": maxy = Integer.parseInt(v); break;
                case "maxcnt": maxcnt = Integer.parseInt(v); break;
                case "mink": mink = Double.parseDouble(v); break;
                case "maxk": maxk = Double.parseDouble(v); break;
                case "out": out = Integer.parseInt(v); break;
                case "dedup": dedup = v.equals("1"); break;
                case "excl": excl = v.equals("1"); break;
                case "negy": negy = v.equals("1"); break;
                case "thr": thr = Integer.parseInt(v); break;
                default: break;
            }
        }
        runSearch(floorY, pearlY, pearlV, destY, err, tc, minxz, maxxz, maxy, maxcnt,
                out, mink, maxk, sameY, dedup, excl, negy, !dbl, t0, t1, ver, thr);
    }

    static void runSearch(final double floorY, final double pearlY, final double pearlV,
            final double destY, final double err, final int tc, final int minxz, final int maxxz,
            final int maxy, final int maxcnt, final int out, final double mink, final double maxk,
            final boolean sameY, final boolean dedup, final boolean excl, final boolean negy,
            final boolean single, final int t0, final int t1, final int ver, final int thr) {
        final boolean dedupF = dedup;
        final List<SearchResult> all = Collections.synchronizedList(new ArrayList<>());
        Thread t = new Thread(() -> {
            SearchEngine e = new SearchEngine(floorY, pearlY, pearlV, destY, err, tc,
                    minxz, maxxz, maxy, maxcnt, thr, Integer.MAX_VALUE,
                    mink, maxk, sameY, false, excl, negy, single, t0, t1, ver);
            e.setStopChecker(() -> false);
            e.setResultConsumer(all::add);
            try { e.search(); } catch (Exception ex) { ex.printStackTrace(); }
        });
        t.start();
        try { t.join(); } catch (InterruptedException ie) {}
        List<SearchResult> list = new ArrayList<>(all);
        list.sort(Comparator.comparingDouble((SearchResult r) -> r.distanceToFlat)
                .thenComparingDouble(r -> r.bestV));
        Set<Long> seen = new HashSet<>();
        List<SearchResult> kept = new ArrayList<>();
        for (SearchResult r : list) {
            if (dedupF && !seen.add(r.canonicalKeyLong())) continue;
            kept.add(r);
            if (kept.size() >= out) break;
        }
        double flat = destY + TNT_EXPLOSION_Y_OFFSET - PEARL_EYE_HEIGHT + err;
        System.out.printf(Locale.ROOT, "flat=%.12f elapsed=0%n", flat);
        for (SearchResult s : kept) {
            System.out.printf(Locale.ROOT,
                "t=%d g1=%d,%d,%d,%d g2=%d,%d,%d,%d total=%.12f dist=%.12f y=%.12f v=%.12f at=%d%n",
                s.blastTick, s.x1, s.y1, s.z1, s.c1, s.x2, s.y2, s.z2, s.c2,
                s.totalDelta, s.distanceToFlat, s.bestY, s.bestV, s.bestAfterTick);
        }
    }
}
