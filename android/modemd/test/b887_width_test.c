/*
 * b887_width_test.c: the carrier width the helper takes from B887's bandwidth code (b887_mhz(), the layouts' B887
 * "widths"), the width a carrier gets while no B825 names it. Logs of one block each: an n78 carrier of 217 RBs at
 * 30 kHz (80 MHz) from an X85 (B887 3.14, code 10) and from an SM8975 (5.0, code 12), and one of 245 RBs (90 MHz) from
 * the SM8975 (5.0, code 13). Runs on the computer (in android/modemd):
 *   cc -w -I test/host -o /tmp/b887_width_test test/b887_width_test.c -lm && /tmp/b887_width_test
 */
#include <sys/socket.h>
/* Bionic-only names; <android/dlext.h> and <sys/prctl.h> come from test/host. */
#ifndef SOCK_CLOEXEC
#define SOCK_CLOEXEC 0
#endif
#ifndef SO_PEERCRED
#define SO_PEERCRED 0
struct ucred { int pid, uid, gid; };
#define accept4(a, b, c, d) accept(a, b, c)
#endif
#define main helper_main
#include "../efira-diagd.c"
#undef main

static int failed;

/* Feeds one log as libdiag hands it over: [u16 length][u16 code][u64 time], then [hex] as the payload. */
static void feed(unsigned code, int sim, const char *hex) {
    int n = (int)strlen(hex) / 2;
    uint8_t *p = malloc((size_t)n + LOG_HEADER);
    for (int i = 0; i < n; i++) { unsigned v = 0; sscanf(hex + 2 * i, "%2x", &v); p[LOG_HEADER + i] = (uint8_t)v; }
    p[0] = (uint8_t)(n + LOG_HEADER); p[1] = (uint8_t)((n + LOG_HEADER) >> 8);
    p[2] = (uint8_t)code; p[3] = (uint8_t)(code >> 8);
    memset(p + 4, 0, 8);
    pthread_mutex_lock(&lock);
    decode_locked(sim, 1, p, n + LOG_HEADER);
    pthread_mutex_unlock(&lock);
    free(p);
}

/* Feeds [hex] as SIM 1's only log and checks the width and spacing its blocks give the carrier of [pci] on [ssb]. */
static void width(const char *what, const char *hex, unsigned ssb, int pci, int mhz, int scs) {
    memset(sims, 0, sizeof sims);
    feed(0xB887, 1, hex);
    const struct nr_tb_info *found = NULL;
    for (int i = 0; i < NR_SLOTS; i++)
        if (sims[0].nr[i].tb.cell.channel == ssb && sims[0].nr[i].tb.cell.pci == pci) found = &sims[0].nr[i].tb;
    int ok = found && found->mhz == mhz && found->scs_khz == scs;
    printf("%s %s: %d MHz, %d kHz", ok ? "ok  " : "FAIL", what, found ? found->mhz : -1, found ? found->scs_khz : -1);
    if (!ok) printf(", wanted %d MHz, %d kHz", mhz, scs);
    printf("\n");
    failed |= !ok;
}

int main(void) {
    width("B887 3.14, vodafone.de n78, code 10",
          "0e0003000000000110018101010000002330880271026126a0278034100880210300d2220300000425029e0929d40252e0999002",
          628800, 625, 80, 30);
    width("B887 5.0, vodafone.de n78, code 12",
          "00000500000000010601fb0201000000635f03037102612620608478903480010102d322ce0208010c00d0002ca00158000dc002",
          628800, 625, 80, 30);
    width("B887 5.0, Telekom.de n78, code 13",
          "00000500000000010a01910201000000215245038b822b27a01180001078002107004222880000018300380931cc106260861003",
          641760, 651, 90, 30);
    /* the codes themselves: the list without 35 and 45 MHz, the whole list, mmWave */
    int ok = b887_mhz(3, 0, 0) == 20 && b887_mhz(6, 0, 0) == 40 && b887_mhz(12, 0, 0) == 100 && b887_mhz(13, 0, 0) == 0
        && b887_mhz(6, 0, 1) == 35 && b887_mhz(8, 0, 1) == 45 && b887_mhz(14, 0, 1) == 100 && b887_mhz(15, 0, 1) == 0
        && b887_mhz(1, 1, 1) == 100 && b887_mhz(2, 1, 0) == 0;
    printf("%s b887_mhz by code\n", ok ? "ok  " : "FAIL");
    failed |= !ok;
    printf(failed ? "FAILED\n" : "all passed\n");
    return failed;
}
