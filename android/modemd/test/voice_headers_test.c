/*
 * voice_headers_test.c: what a call's voice bearer adds to each RTP packet (efira-sdmd v41): LTE 0x4C's PDCP bytes
 * against the RTP packets 0x70 / 0x71 of the same window, as words 12 to 14 of items 0x83 3 and 4. Runs on the computer:
 *   cc -w -I android/modemd/test/host -o /tmp/voice_headers_test android/modemd/test/voice_headers_test.c && /tmp/voice_headers_test
 */
#include <sys/socket.h>
#ifndef SOCK_CLOEXEC
#define SOCK_CLOEXEC 0
#endif
#ifndef SO_PEERCRED
#define SO_PEERCRED 0
struct ucred { int pid, uid, gid; };
#define accept4(a, b, c, d) accept(a, b, c)
#endif
#define main helper_main
#include "../efira-sdmd.c"
#undef main

static int failures = 0;
#define CHECK(cond, ...) do { if (!(cond)) { failures++; printf("FAIL %s:%d: ", __FILE__, __LINE__); printf(__VA_ARGS__); printf("\n"); } } while (0)

static void frame(int radio, int command, uint32_t tick, const uint8_t *payload, int n) {
    uint8_t f[256];
    int total = 16 + n, len1 = total - 2, len2 = len1 - 3;
    memset(f, 0, sizeof f);
    f[0] = 0x7f; f[1] = len1 & 0xff; f[2] = len1 >> 8; f[4] = len2 & 0xff; f[5] = len2 >> 8;
    f[8] = 0xa1; f[9] = (uint8_t)(radio << 5 | 2); f[10] = (uint8_t)command;
    for (int i = 0; i < 4; i++) f[11 + i] = (uint8_t)(tick >> 8 * i);
    memcpy(f + 15, payload, n);
    f[15 + n] = 0x7e;
    packet(f, total);
}

static void le(uint8_t *p, uint32_t v, int n) { for (int i = 0; i < n; i++) p[i] = (uint8_t)(v >> 8 * i); }

/* A packet of [size] bytes with its RTP header, number [seq] of stream [ssrc]. */
static void rtp_packet(int sent, uint32_t tick, int size, int seq, uint32_t ssrc) {
    uint8_t b[16] = {0};
    le(b, size, 2); b[4] = 0x80; b[5] = 100; le(b + 6, seq, 2); le(b + 8, seq * 320, 4); le(b + 12, ssrc, 4);
    frame(0, sent ? 0x70 : 0x71, tick, b, 16);
}

/* 0x4C with an acknowledged bearer and the voice one, up and down. */
static void pdcp(uint32_t tick, int up, int up_bytes, int down, int down_bytes) {
    uint8_t b[12 + 80] = {0};
    le(b, 960, 4); le(b + 4, 960, 4); b[8] = 2; b[9] = 2;
    for (int dir = 0; dir < 2; dir++) {
        uint8_t *e = b + 12 + 40 * dir;
        e[0] = 1; e[1] = 2; le(e + 4, 9, 4); le(e + 8, 9000, 4);
        e[20] = 3; e[21] = 1; le(e + 24, dir ? down : up, 4); le(e + 28, dir ? down_bytes : up_bytes, 4);
    }
    frame(1, 0x4c, tick, b, sizeof b);
}

int main(void) {
    /* 60 packets of AMR-WB 12.65 (45 bytes) each way, 20 ms apart: the window ending at the record holds 48. */
    uint32_t tick = 0xFFFFF000u;                  /* the clock wraps on the way */
    int seq = 0;
    for (; seq < 60; seq++, tick += 655) { rtp_packet(1, tick, 45, seq, 7); rtp_packet(0, tick, 45, seq, 8); }
    uint32_t at = tick - 655 + 100;
    pdcp(at, 48, 48 * 38, 48, 48 * 40);
    CHECK(rtp[1].voice_pdus == 48 && rtp[1].voice_bytes == 48 * 38 && rtp[1].voice_rtp == 48 * 45, "up %u %u %u", rtp[1].voice_pdus, rtp[1].voice_bytes, rtp[1].voice_rtp);
    CHECK(rtp[0].voice_pdus == 0, "one window down was enough");
    pdcp(at, 48, 48 * 38, 48, 48 * 40);
    CHECK(rtp[0].voice_pdus == 48 && rtp[0].voice_bytes == 48 * 40, "down %u %u", rtp[0].voice_pdus, rtp[0].voice_bytes);

    /* One PDU more than packets (RTCP): the last count stays. */
    pdcp(at, 49, 2000, 49, 2000);
    CHECK(rtp[1].voice_bytes == 48 * 38 && rtp[0].voice_bytes == 48 * 40, "an RTCP window was counted");

    /* A silence descriptor in the window: counted up, not down. */
    rtp_packet(1, tick, 19, seq, 7); rtp_packet(0, tick, 19, seq, 8);
    pdcp(tick + 100, 48, 47 * 38 + 12, 48, 47 * 40 + 14);
    CHECK(rtp[1].voice_bytes == 47 * 38 + 12 && rtp[1].voice_rtp == 47 * 45 + 19, "up with silence %u %u", rtp[1].voice_bytes, rtp[1].voice_rtp);
    CHECK(rtp[0].voice_bytes == 48 * 40, "down with two sizes was counted");

    /* A few packets only: the count stays through silence. */
    tick += 655 * 100;
    for (int i = 0; i < 6; i++, tick += 655 * 8) rtp_packet(1, tick, 19, ++seq, 7);
    pdcp(tick - 655 * 8 + 10, 6, 6 * 12, 0, 0);
    CHECK(rtp[1].voice_bytes == 47 * 38 + 12, "silence replaced the count");
    /* Counted while the call began with whole headers (45 bytes a packet): silence brings it down, not up. */
    rtp[1].voice_pdus = 12; rtp[1].voice_bytes = 12 * (33 + 45); rtp[1].voice_rtp = 12 * 45;
    pdcp(tick - 655 * 8 + 10, 6, 6 * 60, 0, 0);
    CHECK(rtp[1].voice_pdus == 12, "a larger one in silence was counted");
    pdcp(tick - 655 * 8 + 10, 6, 6 * 12, 0, 0);
    CHECK(rtp[1].voice_pdus == 6 && rtp[1].voice_bytes == 6 * 12 && rtp[1].voice_rtp == 6 * 19, "stuck at the start %u", rtp[1].voice_bytes);

    /* Received windows of a call: 48 packets of 32 bytes with 5 of headers, and RoHC feedback of 6 bytes beside them. */
    CHECK(voice_down(48, 1776, 48, 32) == 5, "48 alone");
    CHECK(voice_down(49, 1782, 48, 32) == 5 && voice_down(50, 1788, 46, 32) == 5 && voice_down(51, 1794, 50, 32) == 5, "with feedback");
    CHECK(voice_down(50, 1876, 48, 32) == 0 && voice_down(52, 1888, 48, 32) == 0, "with RTCP");
    CHECK(voice_down(48, 1776, 40, 32) == 0 && voice_down(5, 185, 5, 32) == 0, "another count, too few");

    /* Cut short: nothing read. */
    uint8_t cut[20] = {0}; cut[8] = 3; cut[9] = 3;
    frame(1, 0x4c, tick, cut, sizeof cut);

    /* Another stream starts without one. */
    rtp_packet(1, tick, 45, 1, 9);
    CHECK(rtp[1].voice_pdus == 0, "a new stream kept the old count");
    printf(failures ? "%d failed\n" : "voice_headers_test: all passed\n", failures);
    return failures != 0;
}
