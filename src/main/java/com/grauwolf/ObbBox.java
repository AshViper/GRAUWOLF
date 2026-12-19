package com.grauwolf;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

/**
 * 傾いた箱。AABB としての大きさは箱を囲む範囲 (大まかな絞り込み用) で、当たりの計算だけを傾いたまま行う。
 * 弾や視線の判定は inflate / move / expandTowards を挟むので、その後も傾きが残るように上書きする。
 */
public final class ObbBox extends AABB {
    private final Vec3 origin;
    private final Vec3[] edges;
    private final double pad;

    private ObbBox(AABB outer, Vec3 origin, Vec3[] edges, double pad) {
        super(outer.minX, outer.minY, outer.minZ, outer.maxX, outer.maxY, outer.maxZ);
        this.origin = origin;
        this.edges = edges;
        this.pad = pad;
    }

    /** origin の角と、そこから伸びる直交した 3 辺。 */
    static ObbBox of(Vec3 origin, Vec3 x, Vec3 y, Vec3 z) {
        double x0 = origin.x, y0 = origin.y, z0 = origin.z, x1 = x0, y1 = y0, z1 = z0;
        for (Vec3 e : new Vec3[] {x, y, z}) {
            x0 += Math.min(0, e.x);
            y0 += Math.min(0, e.y);
            z0 += Math.min(0, e.z);
            x1 += Math.max(0, e.x);
            y1 += Math.max(0, e.y);
            z1 += Math.max(0, e.z);
        }
        return new ObbBox(new AABB(x0, y0, z0, x1, y1, z1), origin, new Vec3[] {x, y, z}, 0);
    }

    /** 8 頂点。添字のビット 0,1,2 が各辺に対応する。 */
    public Vec3 corner(int i) {
        return point(i & 1, i >> 1 & 1, i >> 2);
    }

    private Vec3 point(double u, double v, double w) {
        return origin.add(edges[0].scale(u)).add(edges[1].scale(v)).add(edges[2].scale(w));
    }

    // 辺を単位とする座標
    private Vec3 toLocal(Vec3 p) {
        Vec3 d = p.subtract(origin);
        return new Vec3(d.dot(edges[0]) / edges[0].lengthSqr(), d.dot(edges[1]) / edges[1].lengthSqr(),
                d.dot(edges[2]) / edges[2].lengthSqr());
    }

    private AABB unit() {
        return new AABB(0, 0, 0, 1, 1, 1).inflate(pad / edges[0].length(), pad / edges[1].length(), pad / edges[2].length());
    }

    @Override
    public Optional<Vec3> clip(Vec3 from, Vec3 to) {
        return unit().clip(toLocal(from), toLocal(to)).map(p -> point(p.x, p.y, p.z));
    }

    @Override
    public boolean contains(double x, double y, double z) {
        return unit().contains(toLocal(new Vec3(x, y, z)));
    }

    @Override
    public AABB move(double x, double y, double z) {
        return new ObbBox(super.move(x, y, z), origin.add(x, y, z), edges, pad);
    }

    @Override
    public AABB move(Vec3 by) {
        return move(by.x, by.y, by.z);
    }

    @Override
    public AABB inflate(double x, double y, double z) {
        return new ObbBox(super.inflate(x, y, z), origin, edges, pad + Math.min(x, Math.min(y, z)));
    }

    // shortcut: 伸ばした分は当たりに含めない。機体の部位には移動量がないので 0 しか来ない
    @Override
    public AABB expandTowards(double x, double y, double z) {
        return new ObbBox(super.expandTowards(x, y, z), origin, edges, pad);
    }
}
