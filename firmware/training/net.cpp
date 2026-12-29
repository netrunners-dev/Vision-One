// The network of the wake word, forward and backward on all cores. For one this small it is many times faster than a
// general library.
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <thread>
#include <vector>

#ifndef W
#define W 64
#endif

namespace {

constexpr int V = W / 8, kBands = 40, kFirst = 5, kIn = kFirst * kBands, kStride = 3;
typedef float vec __attribute__((vector_size(32)));

inline vec load(const float* p) { vec v; std::memcpy(&v, p, 32); return v; }
inline void store(float* p, vec v) { std::memcpy(p, &v, 32); }
#define EACH for (int i = 0; i < V; ++i)

// y[n][W] = x[n][p] a[p][W]
void mul(const float* x, const float* a, float* y, int n, int p) {
  for (int r = 0; r < n; ++r, x += p, y += W) {
    vec sum[V] = {};
    for (int c = 0; c < p; ++c) {
      const float s = x[c];
      EACH sum[i] += s * load(a + c * W + i * 8);
    }
    EACH store(y + i * 8, sum[i]);
  }
}

// g[p][W] += x[n][p]' y[n][W]
void outer(const float* x, const float* y, float* g, int n, int p) {
  for (int from = 0; from < n; from += 48) {
    const int to = std::min(n, from + 48);
    for (int c = 0; c < p; ++c) {
      vec sum[V];
      EACH sum[i] = load(g + c * W + i * 8);
      for (int r = from; r < to; ++r) {
        const float s = x[r * p + c];
        EACH sum[i] += s * load(y + r * W + i * 8);
      }
      EACH store(g + c * W + i * 8, sum[i]);
    }
  }
}

// Each channel looks at its own last k steps.
void deep(const float* x, const float* d, float* y, int steps, int k) {
  for (int t = 0; t < steps; ++t) {
    vec sum[V] = {};
    for (int j = std::max(0, k - 1 - t); j < k; ++j) EACH sum[i] += load(x + (t - k + 1 + j) * W + i * 8) * load(d + j * W + i * 8);
    EACH store(y + t * W + i * 8, sum[i]);
  }
}

void deepBack(const float* x, const float* dy, const float* d, float* dx, float* gd, int steps, int k) {
  for (int t = 0; t < steps; ++t) {
    vec sum[V];
    EACH sum[i] = load(dx + t * W + i * 8);
    for (int j = std::max(0, t + k - steps); j < k; ++j) EACH sum[i] += load(dy + (t + k - 1 - j) * W + i * 8) * load(d + j * W + i * 8);
    EACH store(dx + t * W + i * 8, sum[i]);
  }
  for (int j = 0; j < k; ++j) {
    vec sum[V];
    EACH sum[i] = load(gd + j * W + i * 8);
    for (int t = k - 1 - j; t < steps; ++t) EACH sum[i] += load(x + (t - k + 1 + j) * W + i * 8) * load(dy + t * W + i * 8);
    EACH store(gd + j * W + i * 8, sum[i]);
  }
}

// What a step of the network sees: five hops, of which the first two were already there a step ago.
void input(const uint8_t* clip, int at, int size, float* x, int steps) {
  for (int t = 0; t < steps; ++t, x += kIn)
    for (int h = 0; h < kFirst; ++h) {
      const int hop = t * kStride - 2 + h;
      if (hop < 0) {
        std::memset(x + h * kBands, 0, kBands * 4);
        continue;
      }
      for (int b = 0; b < kBands; ++b) x[h * kBands + b] = clip[hop * kBands + b] * (1 / 40.0f);
      for (int b = at; b < std::min(kBands, at + size); ++b) x[h * kBands + b] = 0;
    }
}

struct Net {
  const float *first, *g0, *b0;
  struct Block { int k; const float *d, *a, *g, *b; };
  std::vector<Block> blocks;
  const float* last;

  Net(const float* p, const int* kernels, int count) {
    first = p, p += kIn * W, g0 = p, p += W, b0 = p, p += W;
    for (int l = 0; l < count; ++l) {
      Block b;
      b.k = kernels[l], b.d = p, p += b.k * W, b.a = p, p += W * W, b.g = p, p += W, b.b = p, p += W;
      blocks.push_back(b);
    }
    last = p;
  }
};

struct Norm {
  float mean[W], scale[W];

  // z = the values with a mean of 0 and a spread of 1, y = what the layer gives. Adds to the statistics.
  void forward(const float* x, float* z, float* y, const float* g, const float* b, int n, float* stats) {
    vec sum[V] = {}, square[V] = {};
    for (int r = 0; r < n; ++r) EACH sum[i] += load(x + r * W + i * 8);
    EACH sum[i] /= float(n);
    for (int r = 0; r < n; ++r) EACH { const vec v = load(x + r * W + i * 8) - sum[i]; square[i] += v * v; }
    EACH store(mean + i * 8, sum[i]);
    float spread[W];
    EACH store(spread + i * 8, square[i]);
    for (int c = 0; c < W; ++c) {
      scale[c] = 1 / std::sqrt(spread[c] / n + 1e-5f);
      stats[c] += mean[c], stats[W + c] += spread[c] / (n - 1);
    }
    const vec none = {};
    for (int r = 0; r < n; ++r) EACH {
      const vec v = (load(x + r * W + i * 8) - load(mean + i * 8)) * load(scale + i * 8), out = v * load(g + i * 8) + load(b + i * 8);
      store(z + r * W + i * 8, v);
      store(y + r * W + i * 8, out > none ? out : none);
    }
  }

  // Turns the slope of what the layer gives into the slope of what it got.
  void backward(const float* z, float* dy, const float* g, const float* b, float* gg, float* gb, int n) {
    vec sum[V] = {}, with[V] = {};
    const vec none = {};
    for (int r = 0; r < n; ++r) EACH {
      const vec v = load(z + r * W + i * 8), slope = load(dy + r * W + i * 8);
      const vec keep = v * load(g + i * 8) + load(b + i * 8) > none ? slope : none;
      sum[i] += keep, with[i] += keep * v;
      store(dy + r * W + i * 8, keep);
    }
    EACH {
      store(gg + i * 8, load(gg + i * 8) + with[i]), store(gb + i * 8, load(gb + i * 8) + sum[i]);
      sum[i] /= float(n), with[i] /= float(n);
    }
    for (int r = 0; r < n; ++r) EACH
      store(dy + r * W + i * 8, (load(dy + r * W + i * 8) - sum[i] - load(z + r * W + i * 8) * with[i]) * load(g + i * 8) * load(scale + i * 8));
  }
};

struct Room {  // where one thread works
  std::vector<float> x, h, y, z, low, d, dy, score, ds, grad, stats, turned;
  double loss[3] = {};
};

float softplus(float v) { return v > 0 ? v + std::log1p(std::exp(-v)) : std::log1p(std::exp(v)); }
float chance(float v) { return 1 / (1 + std::exp(-v)); }

}  // namespace

// One step of learning. kind: 1 the wake word that ends at the hop `end`, 0 something similar, 2 anything else.
// weight: how much an example of each kind counts, and how much a wake word that is found too early does.
extern "C" void fit(const float* params, int size, const int* kernels, int count, const uint8_t* const* clips, const int8_t* kind, const int16_t* end,
                    const uint8_t* hide, int examples, int hops, int group, const float* weight, int threads, float* grad, float* stats, double* loss) {
  const Net net(params, kernels, count);
  const int steps = hops / kStride, groups = examples / group;
  static std::vector<Room> rooms;
  if (int(rooms.size()) < threads) rooms.resize(threads);
  std::vector<float> turned(count * W * W);
  for (int l = 0; l < count; ++l)
    for (int a = 0; a < W; ++a)
      for (int b = 0; b < W; ++b) turned[(l * W + b) * W + a] = net.blocks[l].a[a * W + b];

  std::atomic<int> next{0};
  const auto work = [&](Room& room) {
    const int n = group * steps, all = n * W;
    room.x.resize(n * kIn), room.h.resize(all * (count + 1)), room.y.resize(all), room.z.resize(all * (count + 1)), room.low.resize(all * count);
    room.d.resize(all), room.dy.resize(all), room.score.resize(n), room.ds.resize(n);
    room.grad.assign(size, 0), room.stats.assign((count + 1) * 2 * W, 0), std::fill(room.loss, room.loss + 3, 0);
    std::vector<Norm> norms(count + 1);
    for (int job; (job = next++) < groups;) {
      const int from = job * group;
      for (int e = 0; e < group; ++e) input(clips[from + e], hide[2 * (from + e)], hide[2 * (from + e) + 1], &room.x[e * steps * kIn], steps);
      mul(room.x.data(), net.first, room.y.data(), n, kIn);
      norms[0].forward(room.y.data(), room.z.data(), room.h.data(), net.g0, net.b0, n, room.stats.data());
      for (int l = 0; l < count; ++l) {
        const Net::Block& b = net.blocks[l];
        const float* const h = &room.h[l * all];
        float *const low = &room.low[l * all], *const out = &room.h[(l + 1) * all];
        for (int e = 0; e < group; ++e) deep(h + e * steps * W, b.d, low + e * steps * W, steps, b.k);
        mul(low, b.a, room.y.data(), n, W);
        norms[l + 1].forward(room.y.data(), &room.z[(l + 1) * all], out, b.g, b.b, n, &room.stats[(l + 1) * 2 * W]);
        for (int i = 0; i < all; ++i) out[i] += h[i];
      }
      const float* const top = &room.h[count * all];
      for (int r = 0; r < n; ++r) {
        float sum = net.last[W];
        for (int c = 0; c < W; ++c) sum += top[r * W + c] * net.last[c];
        room.score[r] = sum;
      }

      std::fill(room.ds.begin(), room.ds.end(), 0);
      for (int e = 0; e < group; ++e) {
        // The glasses go by the mean of the last three steps.
        const float* const s = &room.score[e * steps];
        float* const ds = &room.ds[e * steps];
        std::vector<float> mean(steps, -50.0f);
        for (int t = 2; t < steps; ++t) mean[t] = (s[t] + s[t - 1] + s[t - 2]) / 3;
        const auto push = [&](int t, float slope) { for (int i = 0; i < 3; ++i) ds[t - i] += slope / 3; };
        const auto quiet = [&](int a, int b, float w, double& total) {  // the highest four between a and b should be low
          int best[4], found = 0;
          for (int t = std::max(2, a); t <= std::min(steps - 1, b); ++t) {
            int at = found < 4 ? found++ : (mean[t] > mean[best[3]] ? 3 : -1);
            if (at < 0) continue;
            for (; at > 0 && mean[t] > mean[best[at - 1]]; --at) best[at] = best[at - 1];
            best[at] = t;
          }
          for (int i = 0; i < found; ++i) total += w / 4 * softplus(mean[best[i]]), push(best[i], w / 4 * chance(mean[best[i]]));
        };
        const int which = kind[from + e], last = end[from + e] / kStride;
        if (which == 1) {
          int best = std::max(2, last - 1);
          for (int t = best; t <= std::min(steps - 1, last + 8); ++t) if (mean[t] > mean[best]) best = t;
          room.loss[1] += weight[1] * softplus(-mean[best]), push(best, -weight[1] * chance(-mean[best]));
          double early = 0;
          quiet(12, last - 7, weight[3], early);
        } else {
          quiet(12, steps, weight[which], room.loss[which]);
        }
      }

      float* g = room.grad.data() + (net.last - params);
      for (int r = 0; r < n; ++r) {
        const float s = room.ds[r];
        for (int c = 0; c < W; ++c) g[c] += s * top[r * W + c], room.d[r * W + c] = s * net.last[c];
        g[W] += s;
      }
      for (int l = count - 1; l >= 0; --l) {
        const Net::Block& b = net.blocks[l];
        float* const base = room.grad.data();
        const float* const low = &room.low[l * all];
        std::copy(room.d.begin(), room.d.end(), room.y.begin());
        norms[l + 1].backward(&room.z[(l + 1) * all], room.y.data(), b.g, b.b, base + (b.g - params), base + (b.b - params), n);
        outer(low, room.y.data(), base + (b.a - params), n, W);
        mul(room.y.data(), &turned[l * W * W], room.dy.data(), n, W);
        for (int e = 0; e < group; ++e) {
          const int at = e * steps * W;
          deepBack(&room.h[l * all + at], &room.dy[at], b.d, &room.d[at], base + (b.d - params), steps, b.k);
        }
      }
      norms[0].backward(room.z.data(), room.d.data(), net.g0, net.b0, room.grad.data() + (net.g0 - params), room.grad.data() + (net.b0 - params), n);
      outer(room.x.data(), room.d.data(), room.grad.data(), n, kIn);
    }
  };
  std::vector<std::thread> team;
  for (int i = 1; i < threads; ++i) team.emplace_back(work, std::ref(rooms[i]));
  work(rooms[0]);
  for (std::thread& t : team) t.join();

  std::fill(grad, grad + size, 0), std::fill(stats, stats + (count + 1) * 2 * W, 0), std::fill(loss, loss + 3, 0);
  for (int i = 0; i < threads; ++i) {
    for (int p = 0; p < size; ++p) grad[p] += rooms[i].grad[p];
    for (int s = 0; s < (count + 1) * 2 * W; ++s) stats[s] += rooms[i].stats[s] / groups;
    for (int k = 0; k < 3; ++k) loss[k] += rooms[i].loss[k];
  }
}

// The scores of `count` sounds of `hops` hops each. Long ones are cut into pieces, each with what came before it.
extern "C" void run(const float* params, const float* stats, const int* kernels, int count, const uint8_t* clips, long long sounds, long long hops, int threads,
                    float* out) {
  constexpr int kPiece = 1500, kBefore = 70;
  const Net net(params, kernels, count);
  const long long steps = hops / kStride, pieces = (steps + kPiece - 1) / kPiece;
  std::atomic<long long> next{0};
  const auto work = [&] {
    const int most = kPiece + kBefore;
    std::vector<float> x(most * kIn), y(most * W), h(most * W), low(most * W);
    const auto norm = [&](const float* g, const float* b, const float* s, int n, bool add) {
      float scale[W], shift[W];
      for (int c = 0; c < W; ++c) scale[c] = g[c] / std::sqrt(s[W + c] + 1e-5f), shift[c] = b[c] - s[c] * scale[c];
      for (int r = 0; r < n; ++r)
        for (int c = 0; c < W; ++c) {
          const float v = std::max(0.0f, y[r * W + c] * scale[c] + shift[c]);
          h[r * W + c] = add ? h[r * W + c] + v : v;
        }
    };
    for (long long job; (job = next++) < sounds * pieces;) {
      const long long from = job % pieces * kPiece, before = std::min<long long>(from, kBefore), n = std::min(steps - from, (long long)kPiece) + before;
      const uint8_t* const clip = clips + (job / pieces * hops + (from - before) * kStride) * kBands;
      input(clip, 0, 0, x.data(), int(n));
      mul(x.data(), net.first, y.data(), int(n), kIn);
      norm(net.g0, net.b0, stats, int(n), false);
      for (int l = 0; l < count; ++l) {
        const Net::Block& b = net.blocks[l];
        deep(h.data(), b.d, low.data(), int(n), b.k);
        mul(low.data(), b.a, y.data(), int(n), W);
        norm(b.g, b.b, stats + (l + 1) * 2 * W, int(n), true);
      }
      for (long long r = before; r < n; ++r) {
        float sum = net.last[W];
        for (int c = 0; c < W; ++c) sum += h[r * W + c] * net.last[c];
        out[job / pieces * steps + from + r - before] = sum;
      }
    }
  };
  std::vector<std::thread> team;
  for (int i = 1; i < threads; ++i) team.emplace_back(work);
  work();
  for (std::thread& t : team) t.join();
}
