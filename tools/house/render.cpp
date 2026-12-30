// Path tracer for the lights page. Reads scene.txt (make-house.py) and writes one linear float image for the
// unlit house (RGBA) and one per light (RGB, white light at full level). No dependencies.
// Two sets of shapes: V is what the camera sees (walls cut low, no ceiling). L is what a room's own light meets
// (full walls and a ceiling), so a lamp fills its room and leaves only by the doors and windows.
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <thread>
#include <atomic>
#include <vector>
using namespace std;
struct V3 { float x, y, z; };
static V3 operator+(V3 a, V3 b) { return {a.x+b.x, a.y+b.y, a.z+b.z}; }
static V3 operator-(V3 a, V3 b) { return {a.x-b.x, a.y-b.y, a.z-b.z}; }
static V3 operator*(V3 a, float k) { return {a.x*k, a.y*k, a.z*k}; }
static V3 operator*(V3 a, V3 b) { return {a.x*b.x, a.y*b.y, a.z*b.z}; }
static float dot(V3 a, V3 b) { return a.x*b.x + a.y*b.y + a.z*b.z; }
static V3 cross(V3 a, V3 b) { return {a.y*b.z-a.z*b.y, a.z*b.x-a.x*b.z, a.x*b.y-a.y*b.x}; }
static V3 norm(V3 a) { return a * (1.f / sqrtf(dot(a, a))); }
static float at(const V3& v, int k) { return k == 0 ? v.x : k == 1 ? v.y : v.z; }

struct Mat { V3 c; float a; int tex; int glow; };
struct Prim { int type, mat, set; V3 a, b; float r, r2; };   // 0 box, 1 upright cone or cylinder, 2 cylinder along x
struct Light { int kind; V3 p; float r; };                   // 0 disc facing down, 1 ball
struct Node { V3 lo, hi; int left, start, n; };
struct Bvh { vector<Node> nodes; vector<int> order; };
struct Hit { float t; int prim; V3 n; };

static vector<Mat> mats; static vector<Prim> prims; static vector<Light> lights;
static Bvh bvh[2];
static V3 camPos, camTo; static float focal, cx, cy; static int W, H, SPP;

struct Rng { uint64_t s; float f() { s ^= s << 13; s ^= s >> 7; s ^= s << 17; return (uint32_t)(s >> 32) * 2.3283064e-10f; } };

static void bounds(const Prim& p, V3& lo, V3& hi) {
    if (p.type == 0) { lo = p.a; hi = p.b; return; }
    if (p.type == 1) { float r = max(p.r, p.r2); lo = {p.a.x-r, p.a.y-r, p.a.z}; hi = {p.a.x+r, p.a.y+r, p.b.z}; return; }
    lo = {p.a.x, p.a.y-p.r, p.a.z-p.r}; hi = {p.b.x, p.a.y+p.r, p.a.z+p.r};
}
static int build(Bvh& b, int s, int n) {
    Node nd; nd.lo = {1e9f,1e9f,1e9f}; nd.hi = {-1e9f,-1e9f,-1e9f};
    for (int i = s; i < s+n; i++) { V3 l, h; bounds(prims[b.order[i]], l, h);
        nd.lo = {min(nd.lo.x,l.x),min(nd.lo.y,l.y),min(nd.lo.z,l.z)}; nd.hi = {max(nd.hi.x,h.x),max(nd.hi.y,h.y),max(nd.hi.z,h.z)}; }
    nd.start = s; nd.n = n; nd.left = -1;
    int id = b.nodes.size(); b.nodes.push_back(nd);
    if (n <= 2) return id;
    V3 e = nd.hi - nd.lo; int k = e.x > e.y ? (e.x > e.z ? 0 : 2) : (e.y > e.z ? 1 : 2);
    sort(b.order.begin()+s, b.order.begin()+s+n, [&](int i, int j) { V3 l, h, m, o; bounds(prims[i], l, h); bounds(prims[j], m, o); return at(l,k)+at(h,k) < at(m,k)+at(o,k); });
    int m = n/2; build(b, s, m); int r = build(b, s+m, n-m);
    b.nodes[id].left = r; b.nodes[id].n = 0; return id;          // left child is id+1
}
static bool slab(V3 o, V3 inv, V3 lo, V3 hi, float tmax) {
    float a = (lo.x-o.x)*inv.x, b = (hi.x-o.x)*inv.x, t0 = min(a,b), t1 = max(a,b);
    a = (lo.y-o.y)*inv.y; b = (hi.y-o.y)*inv.y; t0 = max(t0,min(a,b)); t1 = min(t1,max(a,b));
    a = (lo.z-o.z)*inv.z; b = (hi.z-o.z)*inv.z; t0 = max(t0,min(a,b)); t1 = min(t1,max(a,b));
    return t1 >= max(t0, 0.f) && t0 < tmax;
}
static const float EPS = 0.02f;
static bool hitPrim(const Prim& p, V3 o, V3 d, V3 inv, float tmax, float& t, V3& n) {
    if (p.type == 0) {
        float t0 = -1e30f, t1 = 1e30f; int k0 = 0, k1 = 0;
        for (int k = 0; k < 3; k++) {
            float a = (at(p.a,k)-at(o,k))*at(inv,k), b = (at(p.b,k)-at(o,k))*at(inv,k); if (a > b) swap(a,b);
            if (a > t0) { t0 = a; k0 = k; } if (b < t1) { t1 = b; k1 = k; }
        }
        if (t1 < t0) return false;
        int k; if (t0 > EPS) { t = t0; k = k0; } else if (t1 > EPS) { t = t1; k = k1; } else return false;
        if (t >= tmax) return false;
        float s = at(d,k) > 0 ? -1.f : 1.f; n = {k==0?s:0, k==1?s:0, k==2?s:0}; return true;
    }
    bool up = p.type == 1;                                       // work with the axis on z
    V3 oo = up ? V3{o.x-p.a.x, o.y-p.a.y, o.z-p.a.z} : V3{o.y-p.a.y, o.z-p.a.z, o.x-p.a.x};
    V3 dd = up ? d : V3{d.y, d.z, d.x};
    float h = up ? p.b.z-p.a.z : p.b.x-p.a.x, r0 = p.r, k = (p.r2-p.r)/h, best = tmax; V3 bn{0,0,1}; bool got = false;
    float A = dd.x*dd.x+dd.y*dd.y-k*k*dd.z*dd.z, R = r0+k*oo.z, B = oo.x*dd.x+oo.y*dd.y-k*R*dd.z, C = oo.x*oo.x+oo.y*oo.y-R*R, q = B*B-A*C;
    if (q > 0 && fabsf(A) > 1e-9f) { q = sqrtf(q); for (float s : {(-B-q)/A, (-B+q)/A}) { float z = oo.z+s*dd.z;
        if (s > EPS && s < best && z >= 0 && z <= h) { best = s; V3 m{oo.x+s*dd.x, oo.y+s*dd.y, 0}; m.z = -k*sqrtf(m.x*m.x+m.y*m.y); bn = norm(m); got = true; } } }
    if (fabsf(dd.z) > 1e-9f) for (int e = 0; e < 2; e++) { float s = ((e ? h : 0)-oo.z)/dd.z, x = oo.x+s*dd.x, y = oo.y+s*dd.y, r = e ? p.r2 : p.r;
        if (s > EPS && s < best && x*x+y*y <= r*r) { best = s; bn = {0,0,e ? 1.f : -1.f}; got = true; } }
    if (!got) return false;
    if (dot(bn, dd) > 0) bn = bn*-1;
    t = best; n = up ? bn : V3{bn.z, bn.x, bn.y}; return true;
}
static bool trace(int set, V3 o, V3 d, float tmax, Hit& h, bool any, Rng& g) {
    V3 inv{1/(fabsf(d.x)<1e-9f?1e-9f:d.x), 1/(fabsf(d.y)<1e-9f?1e-9f:d.y), 1/(fabsf(d.z)<1e-9f?1e-9f:d.z)};
    const Bvh& b = bvh[set]; int st[64], sp = 0; st[sp++] = 0; h.t = tmax; h.prim = -1;
    while (sp) { int id = st[--sp]; const Node& nd = b.nodes[id]; if (!slab(o, inv, nd.lo, nd.hi, h.t)) continue;
        if (nd.left < 0) { for (int i = nd.start; i < nd.start+nd.n; i++) { const Prim& p = prims[b.order[i]]; float t; V3 n;
            if (hitPrim(p, o, d, inv, h.t, t, n)) { float a = mats[p.mat].a; if (a < 1 && g.f() > a) continue;
                h.t = t; h.prim = b.order[i]; h.n = n; if (any) return true; } } }
        else { st[sp++] = nd.left; st[sp++] = id+1; } }
    return h.prim >= 0;
}
static float h1(int a, int b) { uint32_t n = a*374761393u + b*668265263u; n = (n^(n>>13))*1274126177u; return ((n^(n>>16))&0xffff)/65535.f; }
static float smooth1(float x, int row) { int i = floorf(x); float f = x-i; f = f*f*(3-2*f); return h1(i,row)*(1-f)+h1(i+1,row)*f; }
static V3 albedo(const Mat& m, V3 p, V3 n) {
    if (!m.tex || fabsf(n.z) < .5f) return m.c;
    if (m.tex == 1) { float w = 48, h = 6.7f; int j = floorf(p.y/h); float u = p.x/w + h1(j,7); int i = floorf(u);
        float edge = min(p.y/h-j, 1-(p.y/h-j))*h, side = min(u-i, 1-(u-i))*w;
        float grain = .5f*smooth1(p.x/9+i*31, (int)floorf(p.y*1.3f)+j*57)+.5f*smooth1(p.x/3.1f, (int)floorf(p.y*2.4f));
        float k = .78f+.36f*h1(i,j+91)+.16f*(grain-.5f); if (edge < .12f || side < .12f) k *= .5f; return m.c*k; }
    float w = 18; int i = floorf(p.x/w), j = floorf(p.y/w); float e = min(min(p.x/w-i,1-(p.x/w-i)), min(p.y/w-j,1-(p.y/w-j)))*w;
    float k = .92f+.13f*h1(i,j)+.10f*(smooth1(p.x/1.7f,(int)floorf(p.y/1.7f))-.5f); if (e < .15f) k *= .68f; return m.c*k;
}
static V3 cosDir(V3 n, Rng& g) { float r = sqrtf(g.f()), a = 6.2831853f*g.f(), z = sqrtf(max(0.f,1-r*r)); V3 t = norm(fabsf(n.z) > .9f ? cross(n,{1,0,0}) : cross(n,{0,0,1})), b = cross(n,t);
    return norm(t*(r*cosf(a)) + b*(r*sinf(a)) + n*z); }

int main(int argc, char** argv) {
    FILE* f = fopen(argv[1], "r"); string out = argv[2]; SPP = atoi(argv[3]); char k[32];
    while (fscanf(f, "%31s", k) == 1) {
        if (!strcmp(k,"size")) { if (fscanf(f,"%d %d",&W,&H)!=2) return 1; }
        else if (!strcmp(k,"cam")) { if (fscanf(f,"%f %f %f %f %f %f %f %f %f",&camPos.x,&camPos.y,&camPos.z,&camTo.x,&camTo.y,&camTo.z,&focal,&cx,&cy)!=9) return 1; }
        else if (!strcmp(k,"mat")) { Mat m; if (fscanf(f,"%f %f %f %f %d %d",&m.c.x,&m.c.y,&m.c.z,&m.a,&m.tex,&m.glow)!=6) return 1; mats.push_back(m); }
        else if (!strcmp(k,"light")) { Light l; if (fscanf(f,"%d %f %f %f %f",&l.kind,&l.p.x,&l.p.y,&l.p.z,&l.r)!=5) return 1; lights.push_back(l); }
        else if (!strcmp(k,"prim")) { Prim p; if (fscanf(f,"%d %d %d %f %f %f %f %f %f %f %f",&p.type,&p.mat,&p.set,&p.a.x,&p.a.y,&p.a.z,&p.b.x,&p.b.y,&p.b.z,&p.r,&p.r2)!=11) return 1; prims.push_back(p); }
    }
    fclose(f);
    for (int s = 0; s < 2; s++) { for (size_t i = 0; i < prims.size(); i++) if (prims[i].set & (1<<s)) bvh[s].order.push_back(i); build(bvh[s], 0, bvh[s].order.size()); }
    int nl = lights.size(), ch = 4+3*nl; vector<float> img((size_t)W*H*ch, 0.f);
    V3 fw = norm(camTo-camPos), rt = norm(cross(fw,{0,0,1})), up = cross(rt,fw);
    V3 sun = norm({.35f,-.45f,.82f});
    atomic<int> row{0}; vector<thread> pool; int nt = max(1u, thread::hardware_concurrency()-4);
    for (int th = 0; th < nt; th++) pool.emplace_back([&]{ vector<V3> acc(nl); int y; while ((y = row++) < H) for (int x = 0; x < W; x++) {
        Rng g{(uint64_t)(y*(uint64_t)W+x+1)*0x9E3779B97F4A7C15ull}; for (int i = 0; i < 6; i++) g.f();
        V3 base{0,0,0}; float cover = 0; fill(acc.begin(), acc.end(), V3{0,0,0});
        for (int s = 0; s < SPP; s++) {
            float px = x+g.f(), py = y+g.f(); V3 d = norm(fw + rt*((px-cx)/focal) + up*((cy-py)/focal)); Hit h;
            if (trace(0, camPos, d, 1e9f, h, false, g)) {
                cover += 1; V3 p = camPos+d*h.t, n = h.n; const Mat& m0 = mats[prims[h.prim].mat]; V3 tp = albedo(m0, p, n); if (m0.glow == 0) base = base + m0.c*.0f;
                // the unlit house: evening sky plus a low cool sun, one bounce
                V3 q = p+n*EPS, thr = tp;
                for (int b = 0; b < 2; b++) {
                    Hit s2; float c = dot(n,sun); if (c > 0) { V3 sd = norm(sun+V3{g.f()-.5f,g.f()-.5f,g.f()-.5f}*.16f); if (!trace(0,q,sd,1e9f,s2,true,g)) base = base + thr*V3{.62f,.74f,1.f}*(c*.9f); }
                    V3 nd = cosDir(n,g); if (!trace(0,q,nd,1e9f,s2,false,g)) { base = base + thr*V3{.55f,.68f,1.f}*.75f; break; }
                    p = q+nd*s2.t; n = s2.n; q = p+n*EPS; thr = thr*albedo(mats[prims[s2.prim].mat],p,n);
                }
            }
            // each light on its own, inside the full walls. The ground outside shows only in these.
            Hit hv = h; bool seen = h.prim >= 0; V3 p, n, thr;
            if (seen) { p = camPos+d*hv.t; n = hv.n; const Mat& m = mats[prims[hv.prim].mat]; if (m.glow) { acc[m.glow-1] = acc[m.glow-1] + V3{40,40,40}; continue; } thr = albedo(m,p,n); }
            else { if (d.z > -1e-3f) continue; p = camPos + d*((-13.9f-camPos.z)/d.z); n = {0,0,1}; // the ground fades out towards the edge of the picture, so the spill never ends in a line
                float e = min(min(px, W-px), min(py, H-py)) / 170.f; e = min(1.f, max(0.f, e)); e = e*e*(3-2*e)*.055f; thr = {e,e,e}; }
            V3 q = p+n*EPS;
            for (int b = 0; b < 4; b++) {
                for (int i = 0; i < nl; i++) { const Light& L = lights[i]; V3 lp; float lc = 1;
                    if (L.kind == 0) { float r = L.r*sqrtf(g.f()), a = 6.2831853f*g.f(); lp = L.p+V3{r*cosf(a),r*sinf(a),0}; }
                    else { V3 u; do { u = {2*g.f()-1,2*g.f()-1,2*g.f()-1}; } while (dot(u,u) > 1); lp = L.p+u*L.r; }
                    V3 w = lp-q; float r2 = dot(w,w); if (r2 > 300.f*300.f) continue; float r = sqrtf(r2); w = w*(1/r); float c = dot(n,w); if (c <= 0) continue;
                    if (L.kind == 0) { lc = w.z; if (lc <= 0) continue; lc = .35f+.65f*lc; }
                    Hit s2; if (trace(1,q,w,r-.05f,s2,true,g)) continue;
                    acc[i] = acc[i] + thr*(c*lc*min(b ? 6.f : 60.f, 10000.f/max(r2,100.f))); }
                if (b == 3) break;
                V3 nd = cosDir(n,g); Hit s2; if (!trace(1,q,nd,1e9f,s2,false,g)) break;
                p = q+nd*s2.t; n = s2.n; q = p+n*EPS; thr = thr*albedo(mats[prims[s2.prim].mat],p,n);
            }
        }
        float* o = &img[((size_t)y*W+x)*ch]; float iv = 1.f/SPP; o[0]=base.x*iv; o[1]=base.y*iv; o[2]=base.z*iv; o[3]=cover*iv;
        for (int i = 0; i < nl; i++) { o[4+3*i]=acc[i].x*iv; o[5+3*i]=acc[i].y*iv; o[6+3*i]=acc[i].z*iv; }
    } });
    for (auto& t : pool) t.join();
    // display-ready 8-bit: a soft shoulder, then sRGB. Every light is scaled so its own room peaks alike.
    auto enc = [](float v) { v = 1-expf(-v); v = v <= .0031308f ? 12.92f*v : 1.055f*powf(v,1/2.4f)-.055f; return (unsigned char)min(255.f, v*255+.5f); };
    auto save = [&](const string& name, int off, float gain, bool alpha) { FILE* o = fopen(name.c_str(),"wb"); fprintf(o,"P7\nWIDTH %d\nHEIGHT %d\nDEPTH %d\nMAXVAL 255\nTUPLTYPE %s\nENDHDR\n",W,H,alpha?4:3,alpha?"RGB_ALPHA":"RGB");
        for (size_t i = 0; i < (size_t)W*H; i++) { float* v = &img[i*ch]; float a = alpha ? max(v[3],1e-4f) : 1; for (int c = 0; c < 3; c++) fputc(enc(v[off+c]/a*gain),o); if (alpha) fputc((int)(v[3]*255+.5f),o); } fclose(o); };
    save(out+"/base.pam", 0, .12f, true);
    for (int i = 0; i < nl; i++) { vector<float> lum; for (size_t j = 0; j < (size_t)W*H; j++) { float* v = &img[j*ch]; float l = v[4+3*i]*.3f+v[5+3*i]*.6f+v[6+3*i]*.1f; if (l > .02f && v[3] > .5f) lum.push_back(l); }
        sort(lum.begin(), lum.end()); float top = lum.empty() ? 1 : lum[(size_t)(lum.size()*.9f)]; save(out+"/light"+to_string(i)+".pam", 4+3*i, 1.25f/top, false); fprintf(stderr,"light %d p90 %.3f\n",i,top); }
}
