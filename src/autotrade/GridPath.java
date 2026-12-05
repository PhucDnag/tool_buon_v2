package autotrade;

/** Cardinal BFS over server collision tiles. No diagonal corner cutting. */
public final class GridPath {
    public static int[] find(int[] tiles,int width,int height,int sx,int sy,int tx,int ty,int radius) {
        if (tiles==null || width<=0 || height<=0 || (long)width*height>tiles.length
                || sx<0 || sy<0 || sx>=width || sy>=height) return null;

        // Clamp destination coordinates to map boundaries
        tx = Math.max(0, Math.min(width - 1, tx));
        ty = Math.max(0, Math.min(height - 1, ty));

        if (sx == tx && sy == ty) return new int[0];

        int length = width * height, start = sy * width + sx;
        int targetIdx = ty * width + tx;
        boolean targetBlocked = (tiles[targetIdx] == 1 || tiles[targetIdx] == -1);
        int effectiveRadius = Math.max(radius, targetBlocked ? 1 : 0);

        int[] parent = new int[length], queue = new int[length];
        for (int i = 0; i < length; i++) parent[i] = -1;
        int head = 0, tail = 1, end = -1;
        queue[0] = start; parent[start] = start;

        int bestNode = -1, bestDist = Integer.MAX_VALUE;

        while (head < tail) {
            int n = queue[head++], x = n % width, y = n / width;
            int dist = Math.abs(x - tx) + Math.abs(y - ty);
            if (dist < bestDist) {
                bestDist = dist;
                bestNode = n;
            }
            if (dist <= effectiveRadius) { end = n; break; }
            for (int d = 0; d < 4; d++) {
                int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), ny = y + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue;
                int next = ny * width + nx;
                if (parent[next] != -1 || tiles[next] == 1 || tiles[next] == -1) continue;
                parent[next] = n; queue[tail++] = next;
            }
        }

        // If target tile was blocked (e.g. portal arrow inside border wall), fall back to closest reachable walkable tile
        if (end < 0 && targetBlocked && bestNode >= 0 && bestDist <= 3) {
            end = bestNode;
        }

        if (end < 0) return null;
        if (end == start) return new int[0];

        int count = 0; for (int n = end; n != start; n = parent[n]) count++;
        int[] result = new int[count];
        for (int n = end; count > 0; n = parent[n]) result[--count] = n;
        return result;
    }

    public static int clampToTile(int coord, int tileIndex, int tileSize) {
        int min = tileIndex * tileSize + 2;
        int max = tileIndex * tileSize + tileSize - 2;
        if (max < min) return tileIndex * tileSize + tileSize / 2;
        return coord < min ? min : (coord > max ? max : coord);
    }

    /**
     * Resolves the best reachable walkable tile and interior pixel to trigger a
     * portal at (px, py), even when the portal marker sits inside a border wall
     * or on a tile boundary beside an obstacle (e.g. Rừng Chết -> Hang Sói Quỷ,
     * Nghĩa Địa Cát -> Hố Tử Thần).
     * Returns { tileX, tileY, entryPixelX, entryPixelY }, or null if unreachable.
     */
    public static int[] findPortalTarget(int[] tiles, int width, int height,
            int sx, int sy, int px, int py, int tileSize, int attemptRank) {
        if (tiles == null || width <= 0 || height <= 0 || tileSize <= 0
                || (long) width * height > tiles.length
                || sx < 0 || sy < 0 || sx >= width || sy >= height) return null;

        int length = width * height, start = sy * width + sx;
        int[] dist = new int[length], queue = new int[length];
        for (int i = 0; i < length; i++) dist[i] = -1;
        int head = 0, tail = 1;
        queue[0] = start; dist[start] = 0;

        while (head < tail) {
            int n = queue[head++], x = n % width, y = n / width, nextDist = dist[n] + 1;
            for (int d = 0; d < 4; d++) {
                int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), ny = y + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue;
                int next = ny * width + nx;
                if (dist[next] != -1 || tiles[next] == 1 || tiles[next] == -1) continue;
                dist[next] = nextDist; queue[tail++] = next;
            }
        }

        boolean inBounds = px >= 0 && py >= 0 && px < width * tileSize && py < height * tileSize;
        int ctX = Math.max(0, Math.min(width - 1, px / tileSize));
        int ctY = Math.max(0, Math.min(height - 1, py / tileSize));
        if (inBounds) {
            int directIdx = ctY * width + ctX;
            if (dist[directIdx] >= 0 && tiles[directIdx] != 1 && tiles[directIdx] != -1) {
                return new int[] { ctX, ctY, px, py };
            }
        }

        int[] candTile = new int[49];
        int[] candX = new int[49];
        int[] candY = new int[49];
        long[] candScore = new long[49];
        int count = 0;

        for (int dy = -3; dy <= 3; dy++) {
            int cy = ctY + dy;
            if (cy < 0 || cy >= height) continue;
            for (int dx = -3; dx <= 3; dx++) {
                int cx = ctX + dx;
                if (cx < 0 || cx >= width) continue;
                int idx = cy * width + cx;
                if (dist[idx] < 0 || tiles[idx] == 1 || tiles[idx] == -1) continue;
                int nearX = clampToTile(px, cx, tileSize);
                int nearY = clampToTile(py, cy, tileSize);
                long ddx = nearX - px, ddy = nearY - py;
                long d2 = ddx * ddx + ddy * ddy;
                long score = (d2 << 16) + (dist[idx] & 0xFFFF);
                int insert = count++;
                while (insert > 0 && score < candScore[insert - 1]) {
                    candScore[insert] = candScore[insert - 1];
                    candTile[insert] = candTile[insert - 1];
                    candX[insert] = candX[insert - 1];
                    candY[insert] = candY[insert - 1];
                    insert--;
                }
                candScore[insert] = score;
                candTile[insert] = idx;
                candX[insert] = nearX;
                candY[insert] = nearY;
            }
        }

        if (count == 0) return null;
        int closeCount = 1;
        long bestD2 = candScore[0] >>> 16;
        long maxRetryD2 = Math.max(900L, bestD2 + 576L);
        while (closeCount < count && (candScore[closeCount] >>> 16) <= maxRetryD2) {
            closeCount++;
        }
        int pick = attemptRank > 0 ? (attemptRank % closeCount) : 0;
        int chosen = candTile[pick];
        return new int[] { chosen % width, chosen / width, candX[pick], candY[pick] };
    }
}

