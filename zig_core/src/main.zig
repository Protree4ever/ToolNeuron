const std = @import("std");

/// L2-normalizes a [token_count x dim] float32 matrix in-place using 4-wide SIMD vectors
/// so ColBERT MaxSim dot products equal exact cosine similarity.
export fn zig_l2_normalize_matrix(ptr: ?[*]f32, token_count: u32, dim: u32) void {
    const data = ptr orelse return;
    if (token_count == 0 or dim == 0) return;

    var t: u32 = 0;
    while (t < token_count) : (t += 1) {
        const offset: usize = @as(usize, t) * @as(usize, dim);
        const vec = data[offset .. offset + dim];

        var sum_sq: f32 = 0.0;
        var i: u32 = 0;

        while (i + 4 <= dim) : (i += 4) {
            const v: @Vector(4, f32) = vec[i..][0..4].*;
            sum_sq += @reduce(.Add, v * v);
        }
        while (i < dim) : (i += 1) {
            sum_sq += vec[i] * vec[i];
        }

        if (sum_sq > 1e-12) {
            const inv_norm: f32 = 1.0 / @sqrt(sum_sq);
            const inv_vec: @Vector(4, f32) = @splat(inv_norm);
            i = 0;
            while (i + 4 <= dim) : (i += 4) {
                var v: @Vector(4, f32) = vec[i..][0..4].*;
                v *= inv_vec;
                vec[i..][0..4].* = v;
            }
            while (i < dim) : (i += 1) {
                vec[i] *= inv_norm;
            }
        }
    }
}

/// Scans a live token buffer for silent tool-call markers ("<tool_call>")
/// Returns byte index of start tag, or -1 if not found. Zero heap allocations.
export fn zig_find_tool_call(buf: ?[*]const u8, len: usize) i32 {
    const data = buf orelse return -1;
    const needle = "<tool_call>";
    if (len < needle.len) return -1;
    if (std.mem.indexOf(u8, data[0..len], needle)) |idx| {
        return @intCast(idx);
    }
    return -1;
}
