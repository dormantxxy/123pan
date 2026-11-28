/* libpansec —— 百度网盘协议实现
 * 全部协议细节（端点/参数/转存-改名-预览取链流程）都在本 so 内；
 * Java 层只提供：通用 HTTP 执行桥 + JSON→模型适配。
 * 字符串以 RC4 密文进池，运行时解密；JNI 动态注册；无 Java_* 导出符号。
 */
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdarg.h>
#include <stdint.h>
#include <time.h>
#include <unistd.h>
#include <pthread.h>
#include <fcntl.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <sys/auxv.h>
#include <dirent.h>
#include <android/log.h>
#define PLOG(...) __android_log_print(ANDROID_LOG_ERROR, "pansec", __VA_ARGS__)

#include "pansec_secrets.h"
#include "pansec_vm.h"

/* ==================== 字符串池（一次解密） ==================== */
static char *g_pool = NULL;
static pthread_once_t g_once = PTHREAD_ONCE_INIT;

static volatile unsigned char g_obf = 0x5C;   /* volatile：阻断编译器把掩码折叠回明文 KEY */

static void build_key(unsigned char *key, int salt) {
    int j, i;
    for (j = 0; j < 4; j++) {
        const unsigned char *seg = (j == 0) ? g_kx0 : (j == 1) ? g_kx1 : (j == 2) ? g_kx2 : g_kx3;
        for (i = 0; i < 8; i++) {
            unsigned char m = (unsigned char)(g_obf + j * 37 + i * 13);
            key[j * 8 + i] = (unsigned char)(seg[i] ^ m ^ salt);
        }
    }
}

static void rc4_crypt(const unsigned char *in, unsigned int n, unsigned char *out) {
    unsigned char S[256];
    unsigned char key[32];
    int i, j;
    build_key(key, 0);
    for (i = 0; i < 256; i++) S[i] = (unsigned char)i;
    j = 0;
    for (i = 0; i < 256; i++) {
        unsigned char t;
        j = (j + S[i] + key[i % 32]) & 0xFF;
        t = S[i]; S[i] = (unsigned char)S[j]; S[j] = t;
    }
    i = 0; j = 0;
    for (unsigned int k = 0; k < n; k++) {
        unsigned char t;
        i = (i + 1) & 0xFF;
        j = (j + S[i]) & 0xFF;
        t = S[i]; S[i] = (unsigned char)S[j]; S[j] = t;
        out[k] = (unsigned char)(in[k] ^ S[(S[i] + S[j]) & 0xFF]);
    }
    memset(key, 0, sizeof key);
    memset(S, 0, sizeof S);
}

static void pool_init(void) {
    unsigned int half, rest;
    if (g_clen == 0) return;
    g_pool = (char *)malloc(g_clen + 1);
    if (!g_pool) return;
    half = g_clen / 2;
    rest = g_clen - half;
    rc4_crypt(g_encA, half, (unsigned char *)g_pool);
    rc4_crypt(g_encB, rest, (unsigned char *)g_pool + half);
    g_pool[g_clen] = 0;
}

static const char *S(int id) {
    unsigned int off;
    pthread_once(&g_once, pool_init);
    if (!g_pool || id < 0 || id >= K_COUNT) return "";
    off = (unsigned int)(g_off[id] - 0x37);
    if (off >= g_clen) return "";
    return g_pool + off;
}

/* ==================== 竞技场内存（每次 JNI 调用整段回收） ==================== */
typedef struct ABlk { struct ABlk *next; size_t used, cap; } ABlk;
typedef struct { ABlk *head; } Arena;

static void *ar_alloc(Arena *a, size_t n) {
    ABlk *b = a->head;
    void *p;
    n = (n + 15) & ~(size_t)15;
    if (!b || b->cap - b->used < n) {
        size_t cap = n > 8192 ? n + 64 : 32768;
        ABlk *nb = (ABlk *)malloc(sizeof(ABlk) + cap);
        if (!nb) return NULL;
        nb->next = a->head; nb->used = 0; nb->cap = cap;
        a->head = nb; b = nb;
    }
    p = (char *)(b + 1) + b->used;
    b->used += n;
    return p;
}

static void ar_free(Arena *a) {
    ABlk *b = a->head;
    while (b) { ABlk *n = b->next; free(b); b = n; }
    a->head = NULL;
}

static char *ar_str(Arena *a, const char *s) {
    size_t n;
    char *p;
    if (!s) s = "";
    n = strlen(s) + 1;
    p = (char *)ar_alloc(a, n);
    if (p) memcpy(p, s, n);
    return p;
}

/* ==================== 字符串构建器（基于竞技场） ==================== */
typedef struct { Arena *a; char *p; size_t len, cap; } SB;

static void sb_init(SB *b, Arena *a) { b->a = a; b->p = NULL; b->len = 0; b->cap = 0; }

static void sb_need(SB *b, size_t extra) {
    size_t nc;
    char *np;
    if (b->len + extra + 1 <= b->cap) return;
    nc = b->cap ? b->cap * 2 : 512;
    while (nc < b->len + extra + 1) nc *= 2;
    np = (char *)ar_alloc(b->a, nc);
    if (!np) return;
    if (b->p) memcpy(np, b->p, b->len);
    b->p = np; b->cap = nc;
    b->p[b->len] = 0;
}

static void sb_putn(SB *b, const char *s, size_t n) {
    if (!s || n == 0) return;
    sb_need(b, n);
    if (!b->p) return;
    memcpy(b->p + b->len, s, n);
    b->len += n;
    b->p[b->len] = 0;
}

static void sb_puts(SB *b, const char *s) { if (s) sb_putn(b, s, strlen(s)); }
static void sb_putc(SB *b, char c) { sb_need(b, 1); if (!b->p) return; b->p[b->len++] = c; b->p[b->len] = 0; }

static void sb_printf(SB *b, const char *fmt, ...) {
    char tmp[2048];
    va_list ap;
    int n;
    va_start(ap, fmt);
    n = vsnprintf(tmp, sizeof tmp, fmt, ap);
    va_end(ap);
    if (n < 0) return;
    if ((size_t)n < sizeof tmp) { sb_puts(b, tmp); return; }
    {
        char *big = (char *)ar_alloc(b->a, (size_t)n + 1);
        if (!big) return;
        va_start(ap, fmt);
        vsnprintf(big, (size_t)n + 1, fmt, ap);
        va_end(ap);
        sb_puts(b, big);
    }
}

static const char *sb_end(SB *b) {
    if (!b->p) sb_puts(b, "");
    return b->p ? b->p : "";
}

/* ==================== UTF-8 / UTF-16 ==================== */
static void utf8_append_cp(SB *b, unsigned cp) {
    if (cp < 0x80) sb_putc(b, (char)cp);
    else if (cp < 0x800) {
        sb_putc(b, (char)(0xC0 | (cp >> 6)));
        sb_putc(b, (char)(0x80 | (cp & 0x3F)));
    } else if (cp < 0x10000) {
        sb_putc(b, (char)(0xE0 | (cp >> 12)));
        sb_putc(b, (char)(0x80 | ((cp >> 6) & 0x3F)));
        sb_putc(b, (char)(0x80 | (cp & 0x3F)));
    } else {
        sb_putc(b, (char)(0xF0 | (cp >> 18)));
        sb_putc(b, (char)(0x80 | ((cp >> 12) & 0x3F)));
        sb_putc(b, (char)(0x80 | ((cp >> 6) & 0x3F)));
        sb_putc(b, (char)(0x80 | (cp & 0x3F)));
    }
}

/* Java String(UTF-16) -> 真 UTF-8（arena 分配） */
static char *j2utf8(JNIEnv *env, Arena *a, jstring s) {
    const jchar *u;
    jsize n;
    SB b;
    if (!s) return ar_str(a, "");
    u = (*env)->GetStringChars(env, s, NULL);
    n = (*env)->GetStringLength(env, s);
    if (!u) return ar_str(a, "");
    sb_init(&b, a);
    for (jsize i = 0; i < n; i++) {
        unsigned cp = u[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < n) {
            unsigned lo = u[i + 1];
            if (lo >= 0xDC00 && lo <= 0xDFFF) {
                cp = 0x10000 + ((cp - 0xD800) << 10) + (lo - 0xDC00);
                i++;
            }
        }
        utf8_append_cp(&b, cp);
    }
    (*env)->ReleaseStringChars(env, s, u);
    return (char *)sb_end(&b);
}

/* 真 UTF-8 -> Java String */
static jstring utf82j(JNIEnv *env, const char *s) {
    SB b;
    Arena ta;
    jstring out;
    unsigned i = 0;
    size_t n = s ? strlen(s) : 0;
    memset(&ta, 0, sizeof ta);
    sb_init(&b, &ta);
    while (i < n) {
        unsigned char c = (unsigned char)s[i];
        unsigned cp = c;
        int extra = 0;
        if (c >= 0xF0) { cp = c & 0x07; extra = 3; }
        else if (c >= 0xE0) { cp = c & 0x0F; extra = 2; }
        else if (c >= 0xC0) { cp = c & 0x1F; extra = 1; }
        i++;
        while (extra > 0 && i < n && ((unsigned char)s[i] & 0xC0) == 0x80) {
            cp = (cp << 6) | ((unsigned char)s[i] & 0x3F);
            i++; extra--;
        }
        if (cp >= 0x10000) {
            unsigned v = cp - 0x10000;
            sb_putc(&b, (char)0); /* 占位，下面重写为 UTF-16 */
            sb_putc(&b, (char)0);
            {
                unsigned short *w = (unsigned short *)(b.p + b.len - 2);
                w[0] = (unsigned short)(0xD800 + (v >> 10));
                w[1] = (unsigned short)(0xDC00 + (v & 0x3FF));
            }
        } else {
            sb_putc(&b, (char)0);
            sb_putc(&b, (char)0);
            {
                unsigned short *w = (unsigned short *)(b.p + b.len - 2);
                w[0] = (unsigned short)cp;
            }
        }
    }
    out = (*env)->NewString(env, (const jchar *)(b.p ? b.p : (const char *)""),
                            (jsize)(b.len / 2));
    ar_free(&ta);
    return out;
}

/* ==================== URL 编码 / 参数 ==================== */
static int urlenc_unres(unsigned char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
           (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '*' || c == '_';
}

static char *urlenc(Arena *a, const char *s) {
    SB b;
    const unsigned char *p;
    sb_init(&b, a);
    for (p = (const unsigned char *)(s ? s : ""); *p; p++) {
        unsigned char c = *p;
        if (urlenc_unres(c)) sb_putc(&b, (char)c);
        else if (c == ' ') sb_putc(&b, '+');
        else {
            char h[8];
            snprintf(h, sizeof h, "%%%02X", c);
            sb_puts(&b, h);
        }
    }
    return (char *)sb_end(&b);
}

/* 从 URL/文本中取参数（?k= / &k=，值截到 & # 或结尾） */
static char *grab_param(Arena *a, const char *text, const char *key) {
    size_t kl;
    const char *p;
    if (!text || !key) return ar_str(a, "");
    kl = strlen(key);
    for (p = text; *p; p++) {
        if ((*p == '?' || *p == '&') && strncmp(p + 1, key, kl) == 0 && p[1 + kl] == '=') {
            const char *v = p + 1 + kl + 1;
            const char *e = v;
            while (*e && *e != '&' && *e != '#') e++;
            {
                char *o = (char *)ar_alloc(a, (size_t)(e - v) + 1);
                if (!o) return ar_str(a, "");
                memcpy(o, v, (size_t)(e - v));
                o[e - v] = 0;
                return o;
            }
        }
    }
    return ar_str(a, "");
}

/* 百分号解码（最多两轮） */
static char *pct_decode(Arena *a, const char *s) {
    SB b;
    int round;
    char *cur = ar_str(a, s ? s : "");
    for (round = 0; round < 2; round++) {
        const char *p;
        int has = 0;
        for (p = cur; *p; p++) if (*p == '%') { has = 1; break; }
        if (!has) break;
        sb_init(&b, a);
        for (p = cur; *p; p++) {
            if (*p == '%' && p[1] && p[2]) {
                int hi = -1, lo = -1;
                char c1 = p[1], c2 = p[2];
                if (c1 >= '0' && c1 <= '9') hi = c1 - '0';
                else if (c1 >= 'a' && c1 <= 'f') hi = c1 - 'a' + 10;
                else if (c1 >= 'A' && c1 <= 'F') hi = c1 - 'A' + 10;
                if (c2 >= '0' && c2 <= '9') lo = c2 - '0';
                else if (c2 >= 'a' && c2 <= 'f') lo = c2 - 'a' + 10;
                else if (c2 >= 'A' && c2 <= 'F') lo = c2 - 'A' + 10;
                if (hi >= 0 && lo >= 0) {
                    sb_putc(&b, (char)((hi << 4) | lo));
                    p += 2;
                    continue;
                }
            }
            sb_putc(&b, *p);
        }
        cur = (char *)sb_end(&b);
    }
    return cur;
}

/* 折叠连续 '/' */
static char *collapse_slash(Arena *a, const char *s) {
    SB b;
    const char *p;
    int prev = 0;
    sb_init(&b, a);
    for (p = s ? s : ""; *p; p++) {
        if (*p == '/') { if (prev) continue; prev = 1; }
        else prev = 0;
        sb_putc(&b, *p);
    }
    return (char *)sb_end(&b);
}

static void rand_hex(char *out, int n) {
    static const char *H = "0123456789abcdef";
    int i;
    for (i = 0; i < n; i++) out[i] = H[rand() & 15];
    out[n] = 0;
}

/* ==================== 极简 JSON DOM ==================== */
enum { JV_NULL, JV_BOOL, JV_NUM, JV_STR, JV_ARR, JV_OBJ };
typedef struct JV JV;
struct JV {
    int t;
    double num;
    int b;
    char *s;
    JV **items; int n;
    char **keys; JV **vals; int len;
};
typedef struct { const char *s; size_t i, n; Arena *a; int bad; } JP;

static void jv_ws(JP *p) {
    while (p->i < p->n) {
        char c = p->s[p->i];
        if (c == ' ' || c == '\t' || c == '\n' || c == '\r') p->i++;
        else break;
    }
}

static JV *jv_new(JP *p, int t) {
    JV *v = (JV *)ar_alloc(p->a, sizeof(JV));
    if (v) memset(v, 0, sizeof(JV));
    if (v) v->t = t;
    return v;
}

static char *jv_str_raw(JP *p) {
    SB b;
    sb_init(&b, p->a);
    p->i++; /* 开引号 */
    while (p->i < p->n) {
        char c = p->s[p->i++];
        if (c == '"') break;
        if (c == '\\') {
            char e;
            if (p->i >= p->n) break;
            e = p->s[p->i++];
            switch (e) {
                case '"': sb_putc(&b, '"'); break;
                case '\\': sb_putc(&b, '\\'); break;
                case '/': sb_putc(&b, '/'); break;
                case 'b': sb_putc(&b, '\b'); break;
                case 'f': sb_putc(&b, '\f'); break;
                case 'n': sb_putc(&b, '\n'); break;
                case 'r': sb_putc(&b, '\r'); break;
                case 't': sb_putc(&b, '\t'); break;
                case 'u': {
                    unsigned cp = 0;
                    int k;
                    for (k = 0; k < 4 && p->i < p->n; k++) {
                        char h = p->s[p->i++];
                        cp <<= 4;
                        if (h >= '0' && h <= '9') cp |= (unsigned)(h - '0');
                        else if (h >= 'a' && h <= 'f') cp |= (unsigned)(h - 'a' + 10);
                        else if (h >= 'A' && h <= 'F') cp |= (unsigned)(h - 'A' + 10);
                    }
                    if (cp >= 0xD800 && cp <= 0xDBFF && p->i + 1 < p->n &&
                        p->s[p->i] == '\\' && p->s[p->i + 1] == 'u') {
                        unsigned lo = 0;
                        p->i += 2;
                        for (k = 0; k < 4 && p->i < p->n; k++) {
                            char h = p->s[p->i++];
                            lo <<= 4;
                            if (h >= '0' && h <= '9') lo |= (unsigned)(h - '0');
                            else if (h >= 'a' && h <= 'f') lo |= (unsigned)(h - 'a' + 10);
                            else if (h >= 'A' && h <= 'F') lo |= (unsigned)(h - 'A' + 10);
                        }
                        if (lo >= 0xDC00 && lo <= 0xDFFF)
                            cp = 0x10000 + ((cp - 0xD800) << 10) + (lo - 0xDC00);
                    }
                    utf8_append_cp(&b, cp);
                    break;
                }
                default: sb_putc(&b, e); break;
            }
        } else {
            sb_putc(&b, c);
        }
    }
    return (char *)sb_end(&b);
}

static JV *jv_value(JP *p) {
    char c;
    jv_ws(p);
    if (p->i >= p->n) return NULL;
    c = p->s[p->i];
    if (c == '{' || c == '[') {
        int isObj = (c == '{');
        JV *v = jv_new(p, isObj ? JV_OBJ : JV_ARR);
        int cap = 0;
        if (!v) return NULL;
        p->i++;
        jv_ws(p);
        if (p->i < p->n && ((isObj && p->s[p->i] == '}') || (!isObj && p->s[p->i] == ']'))) {
            p->i++;
            return v;
        }
        while (p->i < p->n) {
            if (isObj) {
                char *k;
                JV *val;
                jv_ws(p);
                if (p->i >= p->n || p->s[p->i] != '"') { p->bad = 1; return v; }
                k = jv_str_raw(p);
                jv_ws(p);
                if (p->i >= p->n || p->s[p->i] != ':') { p->bad = 1; return v; }
                p->i++;
                val = jv_value(p);
                if (v->len >= cap) {
                    int nc = cap ? cap * 2 : 8;
                    char **nk = (char **)ar_alloc(p->a, sizeof(char *) * (size_t)nc);
                    JV **nv = (JV **)ar_alloc(p->a, sizeof(JV *) * (size_t)nc);
                    if (!nk || !nv) return v;
                    if (v->len) {
                        memcpy(nk, v->keys, sizeof(char *) * (size_t)v->len);
                        memcpy(nv, v->vals, sizeof(JV *) * (size_t)v->len);
                    }
                    v->keys = nk; v->vals = nv; cap = nc;
                }
                v->keys[v->len] = k;
                v->vals[v->len] = val;
                v->len++;
            } else {
                JV *val = jv_value(p);
                if (v->n >= cap) {
                    int nc = cap ? cap * 2 : 8;
                    JV **ni = (JV **)ar_alloc(p->a, sizeof(JV *) * (size_t)nc);
                    if (!ni) return v;
                    if (v->n) memcpy(ni, v->items, sizeof(JV *) * (size_t)v->n);
                    v->items = ni; cap = nc;
                }
                v->items[v->n++] = val;
            }
            jv_ws(p);
            if (p->i < p->n && p->s[p->i] == ',') { p->i++; continue; }
            if (p->i < p->n && ((isObj && p->s[p->i] == '}') || (!isObj && p->s[p->i] == ']'))) {
                p->i++;
                break;
            }
            p->bad = 1;
            break;
        }
        return v;
    }
    if (c == '"') {
        JV *v = jv_new(p, JV_STR);
        if (v) v->s = jv_str_raw(p);
        return v;
    }
    if (c == 't' && p->i + 4 <= p->n) { p->i += 4; { JV *v = jv_new(p, JV_BOOL); if (v) v->b = 1; return v; } }
    if (c == 'f' && p->i + 5 <= p->n) { p->i += 5; { JV *v = jv_new(p, JV_BOOL); if (v) v->b = 0; return v; } }
    if (c == 'n' && p->i + 4 <= p->n) { p->i += 4; return jv_new(p, JV_NULL); }
    {
        char *end = NULL;
        double d = strtod(p->s + p->i, &end);
        if (end && end != p->s + p->i) {
            JV *v;
            p->i = (size_t)(end - p->s);
            v = jv_new(p, JV_NUM);
            if (v) v->num = d;
            return v;
        }
    }
    p->bad = 1;
    return NULL;
}

static JV *jv_parse(Arena *a, const char *text) {
    JP p;
    if (!text) return NULL;
    p.s = text; p.i = 0; p.n = strlen(text); p.a = a; p.bad = 0;
    return jv_value(&p);
}

static JV *jv_obj(JV *v, const char *key) {
    int i;
    if (!v || v->t != JV_OBJ || !key) return NULL;
    for (i = 0; i < v->len; i++) if (strcmp(v->keys[i], key) == 0) return v->vals[i];
    return NULL;
}

static JV *jv_idx(JV *v, int i) {
    if (!v || v->t != JV_ARR || i < 0 || i >= v->n) return NULL;
    return v->items[i];
}

static const char *jv_s(JV *v) { return (v && v->t == JV_STR && v->s) ? v->s : ""; }

static long jv_int(JV *v, long def) {
    if (!v) return def;
    if (v->t == JV_NUM) return (long)v->num;
    if (v->t == JV_STR) return strtol(v->s, NULL, 10);
    if (v->t == JV_BOOL) return v->b;
    return def;
}

/* 取字符串（数字字段也转成字符串——shareid/uk 等常以数字下发） */
static char *jv_sa(Arena *a, JV *v) {
    if (!v) return ar_str(a, "");
    if (v->t == JV_STR) return ar_str(a, v->s ? v->s : "");
    if (v->t == JV_NUM) {
        char b[64];
        snprintf(b, sizeof b, "%.0f", v->num);
        return ar_str(a, b);
    }
    return ar_str(a, "");
}

/* JSON 字符串转义写出（构建请求体用） */
static void je_esc(SB *b, const char *s) {
    const char *p;
    for (p = s ? s : ""; *p; p++) {
        unsigned char c = (unsigned char)*p;
        switch (c) {
            case '"': sb_puts(b, "\\\""); break;
            case '\\': sb_puts(b, "\\\\"); break;
            case '\n': sb_puts(b, "\\n"); break;
            case '\r': sb_puts(b, "\\r"); break;
            case '\t': sb_puts(b, "\\t"); break;
            default:
                if (c < 0x20) sb_printf(b, "\\u%04x", c);
                else sb_putc(b, (char)c);
        }
    }
}

/* ==================== HTTP 执行桥（回调 Java 通用实现） ==================== */
static JavaVM *g_vm = NULL;
static jclass g_cls = NULL;
static jmethodID g_m_http = NULL;

typedef struct Ctx {
    JNIEnv *env;
    jobject thiz;
    Arena *a;
    char *cookie;
    char *devuid;
    char *ua;      /* P2SP 下载 UA（Java 传入） */
} Ctx;

static char g_randsk[2048];   /* 进程级共享：解析线程写入 BDCLND，下载线程转存/取链要用 */

/* 反调试：被 ptrace 跟踪则拒绝工作 */
/* ==================== 动态环境检测（反 Unidbg / 反 Frida / 反注入） ==================== */
static int check_dynamic_env(void) {
    /* 1) 模块映射地址：真机 arm64 库映射在高地址；Unidbg 常映射在低地址 */
#if defined(__aarch64__)
    if ((uintptr_t)(void *)&check_dynamic_env < 0x100000000ULL) { PLOG("chk1 addr fail"); return 1; }
#endif

    /* 2) 进程 cmdline 必须是我们应用（Unidbg/宿主 JVM 的 cmdline 不是） */
    {
        int fd = open(S(K_dbg_cmdline), O_RDONLY);
        if (fd < 0) { PLOG("chk2 open cmdline fail"); return 1; }
        {
            char buf[256];
            ssize_t n = read(fd, buf, sizeof buf - 1);
            close(fd);
            if (n <= 0) { PLOG("chk2 read fail"); return 1; }
            buf[n] = 0;
            PLOG("cmdline=[%s]", buf);
            if (!strstr(buf, S(K_dbg_pkg))) { PLOG("chk2 pkg fail"); return 1; }
        }
    }

    /* 3) /proc/self/maps：必须含自身与 libc；禁止注入/模拟器痕迹 */
    {
        int fd = open(S(K_dbg_maps), O_RDONLY);
        char *buf;
        ssize_t n;
        if (fd < 0) return 1;
        buf = (char *)malloc(524288);
        if (!buf) { close(fd); return 0; }
        n = 0;
        for (;;) {
            ssize_t r = read(fd, buf + n, (size_t)(524287 - n));
            if (r <= 0) break;
            n += r;
            if (n >= 524287) break;
        }
        close(fd);
        if (n <= 0) { free(buf); return 1; }
        buf[n] = 0;
        if (!strstr(buf, S(K_dbg_self))) {
            char *pp = strstr(buf, "pansec");
            PLOG("chk3 self fail; mapslen=%d pansecptr=%p", (int)n, (void *)pp);
            if (pp) PLOG("ctx=[%.200s]", pp > buf + 100 ? pp - 100 : buf);
            free(buf);
            return 1;
        }
        if (!strstr(buf, S(K_dbg_libc))) { PLOG("chk3 libc fail"); free(buf); return 1; }
        if (strstr(buf, S(K_dbg_f1)) || strstr(buf, S(K_dbg_f2)) || strstr(buf, S(K_dbg_f3)) ||
            strstr(buf, S(K_dbg_f4)) || strstr(buf, S(K_dbg_uni)) || strstr(buf, S(K_dbg_qemu))) {
            PLOG("chk3 frida/unidbg fail");
            free(buf);
            return 1;
        }
        free(buf);
    }

    /* 4) TracerPid（被 ptrace attach） */
    {
        int fd = open(S(K_dbg_status), O_RDONLY);
        if (fd < 0) return 1;
        {
            char buf[4096];
            ssize_t n = read(fd, buf, sizeof buf - 1);
            close(fd);
            if (n <= 0) return 1;
            buf[n] = 0;
            {
                char *p = strstr(buf, S(K_dbg_tp));
                if (p && strtol(p + 10, NULL, 10) > 0) { PLOG("chk4 tracer fail"); return 1; }
            }
        }
    }

    /* 5) 线程名扫描（Frida 的 gum-js-loop / gmain / pool-spawner） */
    {
        DIR *d = opendir(S(K_dbg_task));
        if (d) {
            struct dirent *e;
            while ((e = readdir(d)) != NULL) {
                char path[256];
                int fd;
                if (e->d_name[0] == '.') continue;
                snprintf(path, sizeof path, "%s/%s/comm", S(K_dbg_task), e->d_name);
                fd = open(path, O_RDONLY);
                if (fd >= 0) {
                    char tb[64];
                    ssize_t n = read(fd, tb, sizeof tb - 1);
                    close(fd);
                    if (n > 0) {
                        tb[n] = 0;
                        if (strstr(tb, S(K_dbg_f1)) || strstr(tb, S(K_dbg_f2)) || strstr(tb, S(K_dbg_gmain))) {
                            closedir(d);
                            return 1;
                        }
                    }
                }
            }
            closedir(d);
        }
    }

    /* 6) auxv：真 ARM64 必有 HWCAP；Unidbg 常为 0 */
    if (getauxval(AT_HWCAP) == 0) { PLOG("chk6 auxv fail"); return 1; }

    return 0;
}

static int anti_debug(void) { return check_dynamic_env(); }

/* 看门狗：运行期间每 2 秒巡检，发现注入/模拟器立即终止进程 */
static void *watchdog_main(void *arg) {
    (void)arg;
    for (;;) {
        sleep(2);
        if (check_dynamic_env()) {
            syscall(SYS_exit_group, 9);
            _exit(9);
        }
    }
    return NULL;
}

static char *bridge_http(Ctx *c, const char *method, const char *url, const char *headers, const char *body) {
    JNIEnv *env = c->env;
    jstring jm = NULL, ju = NULL, jh = NULL;
    jbyteArray jb = NULL, r = NULL;
    char *out;
    jsize n;
    jm = (*env)->NewStringUTF(env, method);
    ju = (*env)->NewStringUTF(env, url);
    jh = (*env)->NewStringUTF(env, headers ? headers : "");
    if (body) {
        n = (jsize)strlen(body);
        jb = (*env)->NewByteArray(env, n);
        if (jb) (*env)->SetByteArrayRegion(env, jb, 0, n, (const jbyte *)body);
    }
    r = (jbyteArray)(*env)->CallObjectMethod(env, c->thiz, g_m_http, jm, ju, jh, jb);
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); r = NULL; }
    out = ar_str(c->a, "");
    if (r) {
        n = (*env)->GetArrayLength(env, r);
        if (n > 0) {
            out = (char *)ar_alloc(c->a, (size_t)n + 1);
            if (out) {
                (*env)->GetByteArrayRegion(env, r, 0, n, (jbyte *)out);
                out[n] = 0;
            } else out = ar_str(c->a, "");
        }
        (*env)->DeleteLocalRef(env, r);
    }
    if (jm) (*env)->DeleteLocalRef(env, jm);
    if (ju) (*env)->DeleteLocalRef(env, ju);
    if (jh) (*env)->DeleteLocalRef(env, jh);
    if (jb) (*env)->DeleteLocalRef(env, jb);
    return out;
}

static char *cookie_header(Ctx *c) {
    SB b;
    const char *p = c->cookie;
    int first = 1;
    sb_init(&b, c->a);
    while (p && *p) {
        const char *semi = strchr(p, ';');
        size_t n = semi ? (size_t)(semi - p) : strlen(p);
        const char *s0 = p;
        size_t n0 = n;
        while (n0 && (*s0 == ' ' || *s0 == '\t')) { s0++; n0--; }
        while (n0 && (s0[n0 - 1] == ' ' || s0[n0 - 1] == '\t')) n0--;
        if (n0 && !(n0 >= 6 && strncmp(s0, S(K_bdclnd), 6) == 0)) {
            if (!first) sb_puts(&b, "; ");
            sb_putn(&b, s0, n0);
            first = 0;
        }
        p = semi ? semi + 1 : NULL;
    }
    if (g_randsk[0]) {
        if (!first) sb_puts(&b, "; ");
        sb_printf(&b, "%s%s", S(K_bdclnd), g_randsk);
    }
    return (char *)sb_end(&b);
}

static char *build_headers(Ctx *c, const char *referer, int pcs) {
    SB b;
    const char *ua = pcs ? ((c->ua && c->ua[0]) ? c->ua : S(K_ua_web)) : S(K_ua_web);
    char *ck;
    sb_init(&b, c->a);
    sb_printf(&b, S(K_h_ua), ua);
    sb_puts(&b, S(K_h_acc));
    sb_puts(&b, S(K_h_lang));
    sb_puts(&b, S(K_h_enc));
    sb_printf(&b, S(K_h_ct), S(K_ctype));
    if (referer && referer[0]) sb_printf(&b, S(K_h_ref), referer);
    ck = cookie_header(c);
    if (ck && ck[0]) sb_printf(&b, S(K_h_ck), ck);
    return (char *)sb_end(&b);
}

static char *http_get(Ctx *c, const char *url, const char *referer) {
    return bridge_http(c, "GET", url, build_headers(c, referer, 0), NULL);
}
static char *http_post(Ctx *c, const char *url, const char *referer, const char *body) {
    return bridge_http(c, "POST", url, build_headers(c, referer, 0), body);
}
static char *http_pcs(Ctx *c, const char *url) {
    return bridge_http(c, "POST", url, build_headers(c, S(K_home), 1), " ");
}

/* ==================== VMP 解释器（关键节点字节码执行） ==================== */
static void rc4_prog(int progId, const unsigned char *in, unsigned int n, unsigned char *out) {
    unsigned char S[256];
    unsigned char key[32];
    int i, j;
    build_key(key, (0x11 + progId * 7) & 0xFF);
    for (i = 0; i < 256; i++) S[i] = (unsigned char)i;
    j = 0;
    for (i = 0; i < 256; i++) {
        unsigned char t;
        j = (j + S[i] + key[i % 32]) & 0xFF;
        t = S[i]; S[i] = (unsigned char)S[j]; S[j] = t;
    }
    i = 0; j = 0;
    for (unsigned int k = 0; k < n; k++) {
        unsigned char t;
        i = (i + 1) & 0xFF;
        j = (j + S[i]) & 0xFF;
        t = S[i]; S[i] = (unsigned char)S[j]; S[j] = t;
        out[k] = (unsigned char)(in[k] ^ S[(S[i] + S[j]) & 0xFF]);
    }
    memset(key, 0, sizeof key);
    memset(S, 0, sizeof S);
}

static char *vm_builtin(Ctx *c, int fn, char **args, int argc) {
    switch (fn) {
        case 0: return urlenc(c->a, argc > 0 ? args[0] : "");
        case 1: { char b[32]; snprintf(b, sizeof b, "%ld", (long)time(NULL)); return ar_str(c->a, b); }
        case 2: { char r[48]; rand_hex(r, 40); return ar_str(c->a, r); }
        default: return ar_str(c->a, "");
    }
}

static char *vm_run(Ctx *c, int progId, const char **vars, int nvars) {
    const unsigned char *enc = NULL;
    unsigned int elen = 0, crc = 0;
    static char *dec[8] = {0};
    static int dlen[8] = {0};
    static int dok[8] = {0};
    static pthread_mutex_t vmm = PTHREAD_MUTEX_INITIALIZER;
    char *stack[128];
    int sp = 0, pc = 0;
    switch (progId) {
        case 0: enc = g_vm0; elen = g_vm0_len; crc = g_vm0_crc; break;
        case 1: enc = g_vm1; elen = g_vm1_len; crc = g_vm1_crc; break;
        case 2: enc = g_vm2; elen = g_vm2_len; crc = g_vm2_crc; break;
        case 3: enc = g_vm3; elen = g_vm3_len; crc = g_vm3_crc; break;
        case 4: enc = g_vm4; elen = g_vm4_len; crc = g_vm4_crc; break;
        case 5: enc = g_vm5; elen = g_vm5_len; crc = g_vm5_crc; break;
        case 6: enc = g_vm6; elen = g_vm6_len; crc = g_vm6_crc; break;
        default: return ar_str(c->a, "");
    }
    if (!enc || elen == 0 || progId < 0 || progId > 7) return ar_str(c->a, "");
    pthread_mutex_lock(&vmm);
    if (!dok[progId]) {
        unsigned char *buf = (unsigned char *)malloc(elen);
        if (buf) {
            unsigned int sum = 0, k;
            rc4_prog(progId, enc, elen, buf);
            for (k = 0; k < elen; k++) sum = (sum * 31 + buf[k]) & 0xFFFF;
            if (sum == crc) { dec[progId] = (char *)buf; dlen[progId] = (int)elen; dok[progId] = 1; }
            else free(buf);
        }
    }
    pthread_mutex_unlock(&vmm);
    if (!dok[progId]) return ar_str(c->a, "");
    while (pc < dlen[progId]) {
        unsigned raw = (unsigned char)dec[progId][pc++];
        unsigned op = g_opmap[raw & 0x0F];
        if (op == 0) { /* PUSH const */
            unsigned id = (unsigned char)dec[progId][pc] | ((unsigned char)dec[progId][pc + 1] << 8);
            pc += 2;
            stack[sp++] = (char *)S((int)id);
        } else if (op == 1) { /* LOAD var */
            int slot = (unsigned char)dec[progId][pc++];
            stack[sp++] = (char *)((slot >= 0 && slot < nvars && vars && vars[slot]) ? vars[slot] : "");
        } else if (op == 2) { /* CONCAT n */
            int n = (unsigned char)dec[progId][pc++];
            SB b;
            int k;
            if (n > sp) n = sp;
            if (n < 0) n = 0;
            sb_init(&b, c->a);
            for (k = sp - n; k < sp; k++) if (k >= 0) sb_puts(&b, stack[k]);
            sp -= n;
            stack[sp++] = (char *)sb_end(&b);
        } else if (op == 3) { /* CALL fn argc */
            int fn = (unsigned char)dec[progId][pc++];
            int argc = (unsigned char)dec[progId][pc++];
            char *r = vm_builtin(c, fn, &stack[sp - argc], argc);
            sp -= argc;
            stack[sp++] = r;
        } else if (op == 4) { /* RET */
            return sp > 0 ? stack[sp - 1] : ar_str(c->a, "");
        } else {
            return ar_str(c->a, "");
        }
        if (sp >= 127) return ar_str(c->a, "");
    }
    return sp > 0 ? stack[sp - 1] : ar_str(c->a, "");
}

/* ==================== 百度接口封装 ==================== */
static char *strip1(Arena *a, const char *code) {
    if (code && code[0] == '1' && strlen(code) > 8) return ar_str(a, code + 1);
    return ar_str(a, code ? code : "");
}
static char *add1(Arena *a, const char *code) {
    SB b;
    if (code && code[0] == '1') return ar_str(a, code);
    sb_init(&b, a);
    sb_putc(&b, '1');
    sb_puts(&b, code ? code : "");
    return (char *)sb_end(&b);
}

static char *surl_of(Arena *a, const char *text) {
    char *v;
    if (!text) return ar_str(a, "");
    v = grab_param(a, text, "surl");
    if (v[0] && strlen(v) >= 4) return v;
    {
        const char *m = strstr(text, S(K_baidu_s));
        if (m) {
            const char *p = m + 11;
            const char *e = p;
            while (*e && urlenc_unres((unsigned char)*e) && *e != '*') e++;
            if (e - p >= 4) {
                char *o = (char *)ar_alloc(a, (size_t)(e - p) + 1);
                if (o) { memcpy(o, p, (size_t)(e - p)); o[e - p] = 0; return o; }
            }
        }
    }
    {
        const char *p = text;
        const char *e;
        size_t len;
        while (*p == ' ' || *p == '\t' || *p == '\n' || *p == '\r') p++;
        e = p + strlen(p);
        while (e > p && (e[-1] == ' ' || e[-1] == '\t' || e[-1] == '\n' || e[-1] == '\r')) e--;
        len = (size_t)(e - p);
        if (len >= 6 && len <= 64) {
            size_t i;
            int ok = 1;
            for (i = 0; i < len; i++) {
                char c = p[i];
                if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
                      (c >= '0' && c <= '9') || c == '-' || c == '_')) { ok = 0; break; }
            }
            if (ok) return ar_str(a, p);
        }
    }
    return ar_str(a, "");
}

/* sekey（bdnetdisk 深链内与 verify 的 randsk 同体）→ BDCLND 编码形态 */
static char *sekey_of(Arena *a, const char *text) {
    char *v = grab_param(a, text, S(K_f_sekey));
    if (!v[0]) return ar_str(a, "");
    if (!strchr(v, '%')) return urlenc(a, v);
    return v;
}

static char *api_err(Arena *a, JV *j) {
    SB b;
    sb_init(&b, a);
    if (!j) { sb_puts(&b, S(K_m24)); return (char *)sb_end(&b); }
    {
        long e = jv_int(jv_obj(j, S(K_f_errno)), -1);
        const char *m = jv_s(jv_obj(j, S(K_f_show_msg)));
        if (!m[0]) m = jv_s(jv_obj(j, S(K_f_errmsg)));
        sb_printf(&b, S(K_j20), e);
        if (m[0]) sb_printf(&b, " %s", m);
        sb_puts(&b, "）");
    }
    return (char *)sb_end(&b);
}

static char *bdstoken_get(Ctx *c) {
    char *t;
    JV *j, *res;
    const char *v = "";
    char *u = vm_run(c, 4, NULL, 0);
    t = http_get(c, u, S(K_home));
    j = jv_parse(c->a, t);
    res = jv_obj(j, S(K_f_result));
    if (res && res->t == JV_OBJ) v = jv_s(jv_obj(res, S(K_f_bdstoken)));
    else if (res && res->t == JV_ARR) v = jv_s(jv_obj(jv_idx(res, 0), S(K_f_bdstoken)));
    return ar_str(c->a, v);
}

/* POST /share/verify —— 提取码校验 → randsk */
static char *verify_pwd(Ctx *c, const char *code, const char *pwd) {
    char *s0;
    char *u;
    SB ref, body;
    char *t;
    JV *j;
    g_randsk[0] = 0;
    s0 = strip1(c->a, code);
    {
        const char *vv[1];
        vv[0] = s0;
        u = vm_run(c, 0, vv, 1);
    }
    sb_init(&ref, c->a);
    sb_printf(&ref, "%s%s", S(K_s1), s0);
    sb_init(&body, c->a);
    sb_printf(&body, "%s%s%s", S(K_pwd_body), urlenc(c->a, pwd ? pwd : ""), S(K_vcode_tail));
    t = http_post(c, u, sb_end(&ref), sb_end(&body));
    j = jv_parse(c->a, t);
    if (j && jv_int(jv_obj(j, S(K_f_errno)), -1) == 0)
        return ar_str(c->a, jv_s(jv_obj(j, S(K_f_randsk))));
    return ar_str(c->a, "");
}

/* GET /share/list（web=5，shorturl 形态） */
static JV *share_list_short(Ctx *c, const char *code, const char *pwd, const char *token, const char *dir) {
    char *s0 = strip1(c->a, code);
    int isRoot = (!dir || !dir[0] || strcmp(dir, "0") == 0 || strcmp(dir, "root") == 0 || dir[0] != '/');
    char *base;
    char *u;
    SB f, ref;
    char *t;
    {
        const char *vv[2];
        vv[0] = s0;
        vv[1] = dir;
        base = vm_run(c, isRoot ? 1 : 2, vv, isRoot ? 1 : 2);
    }
    sb_init(&f, c->a);
    sb_puts(&f, base);
    if (pwd && pwd[0]) { sb_puts(&f, S(K_pwd_q)); sb_puts(&f, urlenc(c->a, pwd)); }
    if (token && token[0]) { sb_puts(&f, S(K_bds_q)); sb_puts(&f, urlenc(c->a, token)); }
    u = (char *)sb_end(&f);
    sb_init(&ref, c->a);
    sb_printf(&ref, "%s%s", S(K_s1), s0);
    t = http_get(c, u, sb_end(&ref));
    return jv_parse(c->a, t);
}

static JV *shorturlinfo(Ctx *c, const char *code) {
    char *s1 = add1(c->a, code);
    char *u;
    SB ref;
    char *t;
    {
        const char *vv[1];
        vv[0] = s1;
        u = vm_run(c, 3, vv, 1);
    }
    sb_init(&ref, c->a);
    sb_printf(&ref, "%s%s", S(K_s1), s1);
    t = http_get(c, u, sb_end(&ref));
    return jv_parse(c->a, t);
}

static int ensure_dir(Ctx *c, const char *path, const char *token) {
    SB u, b;
    char *t;
    JV *j;
    long e;
    sb_init(&u, c->a);
    sb_printf(&u, "%s%s%s%s", S(K_pan), S(K_create), urlenc(c->a, token), S(K_ch_q));
    sb_init(&b, c->a);
    sb_printf(&b, S(K_j03), urlenc(c->a, path));
    sb_puts(&b, S(K_isdir_q));
    sb_puts(&b, urlenc(c->a, S(K_block)));
    t = http_post(c, sb_end(&u), S(K_home), sb_end(&b));
    j = jv_parse(c->a, t);
    e = jv_int(jv_obj(j, S(K_f_errno)), -1);
    return e == 0 || e == -8;
}

static int ensure_dir_once(Ctx *c, const char *path, const char *token) {
    SB u;
    char *t;
    JV *j;
    sb_init(&u, c->a);
    sb_printf(&u, "%s%s%s%s%s%s", S(K_pan), S(K_api_list), urlenc(c->a, path),
              S(K_list1_q), S(K_bds_q), urlenc(c->a, token));
    sb_puts(&u, S(K_ch3));
    t = http_get(c, sb_end(&u), S(K_home));
    j = jv_parse(c->a, t);
    if (j && jv_int(jv_obj(j, S(K_f_errno)), -1) == 0) return 1;
    return ensure_dir(c, path, token);
}

typedef struct { char *err; char *to; } Tr;

static Tr transfer_to(Ctx *c, const char *shareId, const char *uk, const char *fsid, const char *dir, const char *token) {
    Tr r;
    SB u, b, tmp;
    char *t;
    JV *j;
    r.err = ar_str(c->a, "");
    r.to = ar_str(c->a, "");
    sb_init(&u, c->a);
    sb_printf(&u, "%s%s%s%s%s%s", S(K_pan), S(K_transfer), urlenc(c->a, shareId),
              S(K_from_q), urlenc(c->a, uk), S(K_bds_q));
    sb_puts(&u, urlenc(c->a, token));
    sb_puts(&u, S(K_ch_q));
    sb_puts(&u, S(K_transfer_q));
    sb_init(&tmp, c->a);
    sb_putc(&tmp, '[');
    sb_puts(&tmp, fsid);
    sb_putc(&tmp, ']');
    sb_init(&b, c->a);
    sb_puts(&b, S(K_fsidlist));
    sb_puts(&b, urlenc(c->a, sb_end(&tmp)));
    sb_puts(&b, S(K_path_q));
    sb_puts(&b, urlenc(c->a, dir));
    t = http_post(c, sb_end(&u), S(K_home), sb_end(&b));
    j = jv_parse(c->a, t);
    if (!j) { r.err = ar_str(c->a, S(K_m24)); return r; }
    if (jv_int(jv_obj(j, S(K_f_errno)), -1) != 0) {
        r.err = api_err(c->a, j);
        return r;
    }
    {
        JV *ex = jv_obj(j, S(K_f_extra));
        JV *l0 = jv_idx(jv_obj(ex, S(K_f_list)), 0);
        const char *to = jv_s(jv_obj(l0, S(K_f_to)));
        r.to = ar_str(c->a, to);
    }
    return r;
}

static char *path_dir(Arena *a, const char *p) {
    const char *s = p ? strrchr(p, '/') : NULL;
    if (!s) return ar_str(a, "");
    {
        char *o = (char *)ar_alloc(a, (size_t)(s - p) + 1);
        if (!o) return ar_str(a, "");
        memcpy(o, p, (size_t)(s - p));
        o[s - p] = 0;
        return o;
    }
}
static char *path_base(Arena *a, const char *p) {
    const char *s = p ? strrchr(p, '/') : NULL;
    return ar_str(a, s ? s + 1 : (p ? p : ""));
}

/* 在目录里找文件（prefix 优先，其次最新） */
static char *find_newest_in_dir(Ctx *c, const char *dir, const char *nameHint, const char *token) {
    SB u;
    char *t;
    JV *j, *arr;
    sb_init(&u, c->a);
    sb_printf(&u, "%s%s%s%s%s%s", S(K_pan), S(K_api_list), urlenc(c->a, dir),
              S(K_order20_q), S(K_bds_q), urlenc(c->a, token));
    sb_puts(&u, S(K_ch3));
    t = http_get(c, sb_end(&u), S(K_home));
    j = jv_parse(c->a, t);
    arr = jv_obj(j, S(K_f_list));
    if (arr && arr->t == JV_ARR) {
        const char *stem = nameHint ? nameHint : "";
        char stemBuf[512];
        const char *dot = strrchr(stem, '.');
        char *newest = NULL;
        int i;
        if (dot) {
            size_t n = (size_t)(dot - stem);
            if (n >= sizeof stemBuf) n = sizeof stemBuf - 1;
            memcpy(stemBuf, stem, n);
            stemBuf[n] = 0;
            stem = stemBuf;
        }
        for (i = 0; i < arr->n; i++) {
            JV *o = jv_idx(arr, i);
            const char *p = jv_s(jv_obj(o, S(K_f_path)));
            if (!p[0]) continue;
            if (!newest) newest = (char *)p;
            if (stem[0] && strncmp(jv_s(jv_obj(o, S(K_f_name))), stem, strlen(stem)) == 0)
                return ar_str(c->a, p);
        }
        if (newest) return ar_str(c->a, newest);
    }
    return ar_str(c->a, "");
}

static char *wait_newest_in_dir(Ctx *c, const char *dir, const char *token) {
    int i;
    for (i = 0; i < 12; i++) {
        char *p = find_newest_in_dir(c, dir, "", token);
        if (p[0]) return p;
        usleep(500000);
    }
    return ar_str(c->a, "");
}

/* 在网盘搜索同文件（md5 或同名兜底） */
static char *find_existing(Ctx *c, const char *name, const char *md5, const char *token) {
    SB u;
    char *t, *key;
    JV *j, *arr;
    const char *dot = strrchr(name ? name : "", '.');
    key = ar_str(c->a, name ? name : "");
    if (dot) {
        size_t n = (size_t)(dot - (name ? name : ""));
        char *o = (char *)ar_alloc(c->a, n + 1);
        if (o) { memcpy(o, name, n); o[n] = 0; key = o; }
    }
    sb_init(&u, c->a);
    sb_printf(&u, "%s%s%s%s", S(K_pan), S(K_search), urlenc(c->a, key), S(K_search_q));
    sb_puts(&u, S(K_bds_q));
    sb_puts(&u, urlenc(c->a, token));
    sb_puts(&u, S(K_ch4));
    t = http_get(c, sb_end(&u), S(K_home));
    j = jv_parse(c->a, t);
    arr = jv_obj(j, S(K_f_list));
    if (arr && arr->t == JV_ARR) {
        const char *fallback = "";
        int i;
        for (i = 0; i < arr->n; i++) {
            JV *o = jv_idx(arr, i);
            const char *p;
            const char *m;
            if (jv_int(jv_obj(o, S(K_f_isdir)), 0) == 1) continue;
            p = jv_s(jv_obj(o, S(K_f_path)));
            if (!p[0]) continue;
            m = jv_s(jv_obj(o, S(K_f_md5)));
            if (md5 && md5[0] && m[0] && strcmp(m, md5) == 0) return ar_str(c->a, p);
            if (!fallback[0] && strcmp(jv_s(jv_obj(o, S(K_f_name))), name ? name : "") == 0)
                fallback = p;
        }
        if (fallback[0]) return ar_str(c->a, fallback);
    }
    return ar_str(c->a, "");
}

static char *rename_file(Ctx *c, const char *path, const char *newname, const char *token) {
    SB u, b, fl;
    char *t;
    JV *j;
    sb_init(&u, c->a);
    sb_printf(&u, "%s%s%s%s", S(K_pan), S(K_filemanager), urlenc(c->a, token), S(K_ch_q));
    sb_init(&fl, c->a);
    sb_puts(&fl, S(K_j10));
    je_esc(&fl, path);
    sb_puts(&fl, S(K_j15));
    je_esc(&fl, newname);
    sb_puts(&fl, S(K_j13));
    sb_init(&b, c->a);
    sb_puts(&b, S(K_filelist));
    sb_puts(&b, urlenc(c->a, sb_end(&fl)));
    t = http_post(c, sb_end(&u), S(K_home), sb_end(&b));
    j = jv_parse(c->a, t);
    if (j && jv_int(jv_obj(j, S(K_f_errno)), -1) == 0) return ar_str(c->a, "");
    return api_err(c->a, j);
}

static int wait_name(Ctx *c, const char *dir, const char *name, const char *token) {
    int i;
    for (i = 0; i < 10; i++) {
        SB u;
        char *t;
        JV *j, *arr;
        sb_init(&u, c->a);
        sb_printf(&u, "%s%s%s%s%s%s", S(K_pan), S(K_api_list), urlenc(c->a, dir),
                  S(K_order50_q), S(K_bds_q), urlenc(c->a, token));
        sb_puts(&u, S(K_j02));
        sb_printf(&u, "%ld", (long)(time(NULL) * 1000));
        t = http_get(c, sb_end(&u), S(K_home));
        j = jv_parse(c->a, t);
        arr = jv_obj(j, S(K_f_list));
        if (arr && arr->t == JV_ARR) {
            int k;
            for (k = 0; k < arr->n; k++) {
                if (strcmp(jv_s(jv_obj(jv_idx(arr, k), S(K_f_name))), name) == 0) return 1;
            }
        }
        usleep(500000);
    }
    return 0;
}

/* ==================== PCS 取链 ==================== */
static char *pcs_url_from_body(Arena *a, const char *body) {
    JV *j = jv_parse(a, body);
    JV *urls = jv_obj(j, S(K_f_urls));
    const char *u = jv_s(jv_obj(jv_idx(urls, 0), S(K_f_url)));
    if (u[0]) return ar_str(a, u);
    {
        const char *m = strstr(body ? body : "", S(K_j19));
        if (m) {
            const char *p = m + 7;
            const char *e = strchr(p, '"');
            if (e) {
                char *o = (char *)ar_alloc(a, (size_t)(e - p) + 1);
                if (o) { memcpy(o, p, (size_t)(e - p)); o[e - p] = 0; return o; }
            }
        }
    }
    return ar_str(a, "");
}

static char *pcs_by_path(Ctx *c, const char *path) {
    const char *vv[2];
    vv[0] = path;
    vv[1] = c->devuid;
    return pcs_url_from_body(c->a, http_pcs(c, vm_run(c, 5, vv, 2)));
}

static char *pcs_by_dlink(Ctx *c, const char *md5, const char *fid, const char *dlink) {
    char *dstime, *sign, *expires, *r, *rq;
    const char *vv[7];
    if (!md5[0] || !fid[0] || !dlink[0]) return ar_str(c->a, "");
    dstime = grab_param(c->a, dlink, S(K_f_dstime));
    sign = grab_param(c->a, dlink, S(K_f_sign));
    expires = grab_param(c->a, dlink, S(K_f_expires));
    r = grab_param(c->a, dlink, S(K_f_r));
    if (!expires[0]) expires = ar_str(c->a, "8h");
    {
        SB rb;
        sb_init(&rb, c->a);
        if (r[0]) { sb_puts(&rb, "&r="); sb_puts(&rb, urlenc(c->a, r)); }
        rq = (char *)sb_end(&rb);
    }
    vv[0] = md5;
    vv[1] = fid;
    vv[2] = dstime;
    vv[3] = sign;
    vv[4] = expires;
    vv[5] = c->devuid;
    vv[6] = rq;
    return pcs_url_from_body(c->a, http_pcs(c, vm_run(c, 6, vv, 7)));
}

static char *json_err(Arena *a, const char *msg) {
    SB b;
    sb_init(&b, a);
    sb_puts(&b, S(K_j04));
    je_esc(&b, msg ? msg : "");
    sb_puts(&b, "\"}");
    return (char *)sb_end(&b);
}

static char *do_resolve(Ctx *c, const char *sourceUrl, const char *keyIn, const char *pwd, const char *pdirOrNull) {
    char *code = (keyIn && keyIn[0]) ? ar_str(c->a, keyIn) : surl_of(c->a, sourceUrl);
    char *token;
    JV *j, *arr;
    const char *pdir;
    const char *dir;
    int usedFrag = 0;
    if (!code[0]) return json_err(c->a, S(K_m11));
    if (!c->cookie[0]) return json_err(c->a, S(K_m17));
    token = bdstoken_get(c);
    if (pwd && pwd[0]) {
        char *rs = verify_pwd(c, code, pwd);
        if (rs[0]) { strncpy(g_randsk, rs, sizeof g_randsk - 1); g_randsk[sizeof g_randsk - 1] = 0; }
    }
    if (!g_randsk[0]) {
        char *sk = sekey_of(c->a, sourceUrl);
        if (sk[0]) { strncpy(g_randsk, sk, sizeof g_randsk - 1); g_randsk[sizeof g_randsk - 1] = 0; }
    }
    pdir = ar_str(c->a, (pdirOrNull && pdirOrNull[0]) ? pdirOrNull : "0");
    dir = pdir;
    if (strcmp(dir, "0") == 0) {
        const char *f = strstr(sourceUrl ? sourceUrl : "", S(K_j01));
        if (f) {
            const char *e = f + 7;
            const char *h = strchr(e, '#');
            size_t n = h ? (size_t)(h - e) : strlen(e);
            char *frag = (char *)ar_alloc(c->a, n + 1);
            if (frag && n) {
                char *p2;
                memcpy(frag, e, n);
                frag[n] = 0;
                p2 = collapse_slash(c->a, pct_decode(c->a, frag));
                if (p2[0] == '/' && strcmp(p2, "/") != 0) { dir = p2; usedFrag = 1; }
            }
        }
    }
    j = share_list_short(c, code, pwd, token, dir);
    if (usedFrag && (!j || jv_int(jv_obj(j, S(K_f_errno)), -1) != 0)) {
        j = share_list_short(c, code, pwd, token, pdir);
    }
    arr = jv_obj(j, S(K_f_list));
    if (!arr || arr->t != JV_ARR) {
        long errno = j ? jv_int(jv_obj(j, S(K_f_errno)), -999) : -999;
        const char *msg = j ? jv_s(jv_obj(j, S(K_f_show_msg))) : "";
        const char *tip = (!pwd || !pwd[0])
                ? S(K_m22)
                : ((errno == -9 || errno == 140)
                   ? S(K_m09)
                   : S(K_m07));
        SB eb;
        sb_init(&eb, c->a);
        sb_puts(&eb, S(K_m13));
        sb_printf(&eb, "%ld", errno);
        if (msg[0]) sb_printf(&eb, " %s", msg);
        sb_puts(&eb, "）：");
        sb_puts(&eb, tip);
        return json_err(c->a, (char *)sb_end(&eb));
    }
    if (arr->n == 0) return json_err(c->a, S(K_m18));
    {
        const char *uk = jv_sa(c->a, jv_obj(j, S(K_f_uk)));
        char *shareId = ar_str(c->a, "");
        JV *si = shorturlinfo(c, code);
        SB out;
        if (si) {
            const char *sid = jv_sa(c->a, jv_obj(si, S(K_f_shareid)));
            if (sid[0]) shareId = ar_str(c->a, sid);
            if (!uk[0]) {
                const char *uk2 = jv_sa(c->a, jv_obj(si, S(K_f_uk)));
                if (uk2[0]) uk = uk2;
            }
        }
        if (!uk[0]) uk = grab_param(c->a, sourceUrl, S(K_f_shareuk));
        if (!shareId[0]) shareId = grab_param(c->a, sourceUrl, S(K_f_shareid));
        sb_init(&out, c->a);
        sb_puts(&out, S(K_j05));
        {
            int i;
            for (i = 0; i < arr->n; i++) {
                JV *o = jv_idx(arr, i);
                const char *name = jv_s(jv_obj(o, S(K_f_name)));
                const char *path = jv_s(jv_obj(o, S(K_f_path)));
                const char *md5 = jv_s(jv_obj(o, S(K_f_md5)));
                const char *dlink = jv_s(jv_obj(o, S(K_f_dlink)));
                long isdir = jv_int(jv_obj(o, S(K_f_isdir)), 0);
                long fsid = jv_int(jv_obj(o, S(K_f_fsid)), 0);
                long size = jv_int(jv_obj(o, S(K_f_size)), 0);
                SB pk;
                if (!name[0]) {
                    const char *sl = strrchr(path, '/');
                    name = sl ? sl + 1 : path;
                }
                if (i) sb_putc(&out, ',');
                sb_puts(&out, S(K_j07));
                je_esc(&out, name);
                sb_printf(&out, S(K_j18),
                          size, isdir ? "true" : "false");
                sb_init(&pk, c->a);
                sb_puts(&pk, md5);
                sb_putc(&pk, '|');
                sb_puts(&pk, uk);
                sb_puts(&pk, "-250528-");
                sb_printf(&pk, "%ld", fsid);
                sb_putc(&pk, '|');
                sb_puts(&pk, dlink);
                sb_putc(&pk, '|');
                sb_puts(&pk, path);
                sb_putc(&pk, '|');
                sb_puts(&pk, shareId);
                sb_putc(&pk, '|');
                sb_puts(&pk, uk);
                je_esc(&out, (char *)sb_end(&pk));
                sb_puts(&out, S(K_j11));
                je_esc(&out, dlink);
                sb_puts(&out, S(K_j16));
                je_esc(&out, path);
                sb_puts(&out, "\"}");
            }
        }
        sb_puts(&out, "]}");
        return (char *)sb_end(&out);
    }
}

static char *do_download_url(Ctx *c, const char *pack) {
    char *parts[8];
    int np = 0;
    const char *md5, *fid, *dlink, *path, *shareId, *uk, *fsid, *name;
    int isTxt = 0;
    char *out = ar_str(c->a, "");
    char *why = ar_str(c->a, "");
    char *refreshPath = ar_str(c->a, "");
    {
        char *tmp = ar_str(c->a, pack ? pack : "");
        char *start = tmp;
        char *q = tmp;
        while (*q && np < 8) {
            if (*q == '|') { *q = 0; parts[np++] = start; start = q + 1; }
            q++;
        }
        if (np < 8) parts[np++] = start;
    }
    md5 = np > 0 ? parts[0] : "";
    fid = np > 1 ? parts[1] : "";
    dlink = np > 2 ? parts[2] : "";
    path = np > 3 ? parts[3] : "";
    shareId = np > 4 ? parts[4] : "";
    uk = np > 5 ? parts[5] : "";
    fsid = strrchr(fid, '-');
    fsid = fsid ? fsid + 1 : "";
    name = strrchr(path, '/');
    name = name ? name + 1 : path;
    {
        size_t ln = strlen(name);
        if (ln >= 4 && strcasecmp(name + ln - 4, ".txt") == 0) isTxt = 1;
    }
    if (anti_debug()) return json_err(c->a, S(K_m16));
    if (!shareId[0] || !fsid[0])
        return json_err(c->a, S(K_m14));
    {
        char *token = bdstoken_get(c);
        if (!token[0]) {
            why = ar_str(c->a, S(K_m03));
        } else {
            char *dir;
            ensure_dir_once(c, S(K_dirs), token);
            {
                SB db;
                char tbuf[32];
                struct tm tmv;
                time_t now = time(NULL);
                localtime_r(&now, &tmv);
                strftime(tbuf, sizeof tbuf, S(K_j21), &tmv);
                sb_init(&db, c->a);
                sb_puts(&db, S(K_dirt));
                sb_puts(&db, tbuf);
                dir = (char *)sb_end(&db);
            }
            {
                char *real = ar_str(c->a, name);
                Tr tr = transfer_to(c, shareId, uk, fsid, dir, token);
                char *landed = ar_str(c->a, "");
                if (tr.err[0] && (strstr(tr.err, S(K_m06)) || strstr(tr.err, "-9"))) {
                    ensure_dir(c, dir, token);
                    tr = transfer_to(c, shareId, uk, fsid, dir, token);
                }
                if (!tr.err[0]) {
                    landed = tr.to[0] ? ar_str(c->a, tr.to) : wait_newest_in_dir(c, dir, token);
                    if (!landed[0]) {
                        SB eb;
                        sb_init(&eb, c->a);
                        sb_puts(&eb, S(K_m19));
                        sb_puts(&eb, dir);
                        sb_puts(&eb, S(K_m27));
                        why = (char *)sb_end(&eb);
                    }
                } else if (strstr(tr.err, S(K_m08))) {
                    landed = find_existing(c, real, md5, token);
                    if (!landed[0]) {
                        SB eb;
                        sb_init(&eb, c->a);
                        sb_puts(&eb, S(K_m21));
                        sb_puts(&eb, real);
                        why = (char *)sb_end(&eb);
                    }
                } else {
                    SB eb;
                    sb_init(&eb, c->a);
                    sb_puts(&eb, S(K_m20));
                    sb_puts(&eb, tr.err);
                    sb_puts(&eb, S(K_m25));
                    sb_puts(&eb, dir);
                    sb_puts(&eb, "）");
                    why = (char *)sb_end(&eb);
                }
                if (landed[0]) {
                    char *pdir2 = path_dir(c->a, landed);
                    char *landedName = path_base(c->a, landed);
                    char *txtPath;
                    int renamed = 0;
                    {
                        SB tb;
                        sb_init(&tb, c->a);
                        sb_puts(&tb, landed);
                        if (!isTxt) sb_puts(&tb, ".txt");
                        txtPath = (char *)sb_end(&tb);
                    }
                    if (!isTxt) {
                        SB nn;
                        char *rn;
                        sb_init(&nn, c->a);
                        sb_puts(&nn, landedName);
                        sb_puts(&nn, ".txt");
                        rn = rename_file(c, landed, (char *)sb_end(&nn), token);
                        if (rn[0]) {
                            SB eb;
                            sb_init(&eb, c->a);
                            sb_puts(&eb, S(K_m10));
                            sb_puts(&eb, rn);
                            why = (char *)sb_end(&eb);
                        } else {
                            renamed = 1;
                            wait_name(c, pdir2, (char *)sb_end(&nn), token);
                        }
                    }
                    if (!why[0]) {
                        out = pcs_by_path(c, txtPath);
                        if (!out[0]) why = ar_str(c->a, S(K_m23));
                    }
                    if (renamed) rename_file(c, txtPath, landedName, token);
                    refreshPath = ar_str(c->a, landed);
                }
            }
        }
    }
    if (!out[0]) {
        if (isTxt) {
            out = pcs_by_dlink(c, md5, fid, dlink);
            if (out[0]) why = ar_str(c->a, "");
        }
        if (!out[0]) {
            SB eb;
            sb_init(&eb, c->a);
            sb_puts(&eb, S(K_m15));
            sb_puts(&eb, why[0] ? why : S(K_m12));
            sb_puts(&eb, S(K_m26));
            return json_err(c->a, (char *)sb_end(&eb));
        }
    }
    {
        SB jb;
        sb_init(&jb, c->a);
        sb_puts(&jb, S(K_j06));
        je_esc(&jb, out);
        sb_puts(&jb, S(K_j17));
        je_esc(&jb, refreshPath);
        sb_puts(&jb, S(K_j14));
        je_esc(&jb, md5);
        sb_puts(&jb, S(K_j12));
        je_esc(&jb, fid);
        sb_puts(&jb, S(K_j11));
        je_esc(&jb, dlink);
        sb_puts(&jb, "\"}");
        return (char *)sb_end(&jb);
    }
}

static char *do_refresh(Ctx *c, const char *path, const char *md5, const char *fid, const char *dlink) {
    char *u = ar_str(c->a, "");
    SB b;
    if (anti_debug()) return ar_str(c->a, S(K_j09));
    if (path && path[0]) u = pcs_by_path(c, path);
    if (!u[0]) u = pcs_by_dlink(c, md5 ? md5 : "", fid ? fid : "", dlink ? dlink : "");
    sb_init(&b, c->a);
    sb_puts(&b, S(K_j08));
    je_esc(&b, u);
    sb_puts(&b, "\"}");
    return (char *)sb_end(&b);
}

/* ==================== JNI 入口（动态注册，无 Java_* 导出） ==================== */
static jstring JNICALL n_resolve(JNIEnv *env, jobject thiz, jstring jlink, jstring jkey,
                              jstring jpwd, jstring jpdir, jstring jcookie, jstring jdev) {
    Arena a;
    Ctx c;
    char *r;
    jstring out;
    memset(&a, 0, sizeof a);
    memset(&c, 0, sizeof c);
    c.env = env;
    c.thiz = thiz;
    c.a = &a;
    if (anti_debug()) return utf82j(env, S(K_m05));
    c.cookie = j2utf8(env, &a, jcookie);
    c.devuid = j2utf8(env, &a, jdev);
    c.ua = ar_str(&a, "");
    g_randsk[0] = 0;
    r = do_resolve(&c, j2utf8(env, &a, jlink), j2utf8(env, &a, jkey),
                   j2utf8(env, &a, jpwd), j2utf8(env, &a, jpdir));
    out = utf82j(env, r ? r : "");
    ar_free(&a);
    return out;
}

static jstring JNICALL n_download(JNIEnv *env, jobject thiz, jstring jpack, jstring jcookie,
                               jstring jdev, jstring jua) {
    Arena a;
    Ctx c;
    char *r;
    jstring out;
    memset(&a, 0, sizeof a);
    memset(&c, 0, sizeof c);
    c.env = env;
    c.thiz = thiz;
    c.a = &a;
    if (anti_debug()) return utf82j(env, S(K_m04));
    c.cookie = j2utf8(env, &a, jcookie);
    c.devuid = j2utf8(env, &a, jdev);
    c.ua = j2utf8(env, &a, jua);
    r = do_download_url(&c, j2utf8(env, &a, jpack));
    out = utf82j(env, r ? r : "");
    ar_free(&a);
    return out;
}

static jstring JNICALL n_refresh(JNIEnv *env, jobject thiz, jstring jpath, jstring jmd5,
                              jstring jfid, jstring jdlink, jstring jcookie, jstring jdev,
                              jstring jua) {
    Arena a;
    Ctx c;
    char *r;
    jstring out;
    memset(&a, 0, sizeof a);
    memset(&c, 0, sizeof c);
    c.env = env;
    c.thiz = thiz;
    c.a = &a;
    if (anti_debug()) return utf82j(env, S(K_j09));
    c.cookie = j2utf8(env, &a, jcookie);
    c.devuid = j2utf8(env, &a, jdev);
    c.ua = j2utf8(env, &a, jua);
    r = do_refresh(&c, j2utf8(env, &a, jpath), j2utf8(env, &a, jmd5),
                   j2utf8(env, &a, jfid), j2utf8(env, &a, jdlink));
    out = utf82j(env, r ? r : "");
    ar_free(&a);
    return out;
}

__attribute__((visibility("default")))
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    JNIEnv *env = NULL;
    jclass cls;
    static const JNINativeMethod ms[] = {
        {"nativeResolve",
         "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
         (void *)n_resolve},
        {"nativeDownloadUrl",
         "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
         (void *)n_download},
        {"nativeRefresh",
         "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
         (void *)n_refresh},
    };
    (void)reserved;
    g_vm = vm;
    /* 禁止非 root 进程 ptrace attach / core dump（加大内存 dump 难度） */
    prctl(PR_SET_DUMPABLE, 0, 0, 0, 0);
    /* 动态环境检测：Unidbg/Frida 环境下直接拒绝加载 */
    { int cr = check_dynamic_env(); PLOG("JNI_OnLoad check=%d", cr); if (cr) return JNI_ERR; }
    {
        pthread_t wt;
        if (pthread_create(&wt, NULL, watchdog_main, NULL) == 0) pthread_detach(wt);
    }
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    srand((unsigned)(time(NULL) ^ (unsigned)getpid()));
    cls = (*env)->FindClass(env, S(K_cls));
    if (!cls) return JNI_ERR;
    g_cls = (jclass)(*env)->NewGlobalRef(env, cls);
    if (!g_cls) return JNI_ERR;
    g_m_http = (*env)->GetMethodID(env, g_cls, "bridgeHttp",
                                   "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;[B)[B");
    if (!g_m_http) return JNI_ERR;
    if ((*env)->RegisterNatives(env, g_cls, ms, 3) != 0) return JNI_ERR;
    return JNI_VERSION_1_6;
}

