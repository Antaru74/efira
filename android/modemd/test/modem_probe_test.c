/*
 * modem_probe_test.c: whether the modem has joined the kernel's DIAG driver (modem_probe in efira-diagd.c), against a
 * fake libdiag: the driver's DCI list and its answer to the file system's query, as on a phone whose modem never
 * registered (1007 for every command) and on ordinary ones. Build and run (in android/modemd):
 *   cc -w -I test/host -o /tmp/modem_probe_test test/modem_probe_test.c -lm && /tmp/modem_probe_test
 */
#include <assert.h>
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
#include "../efira-diagd.c"
#undef main

/* The fake: the DCI list per processor (-1: the library will not say), and the driver's answer to a query on each
 * file system subsystem; an accepted query is answered at once unless [mute]. */
static int listed[2], said13, said3e, mute, sends;
static unsigned char asked[16][4];

static int dci_list(int processor, uint16_t *mask) {
    if (processor < 0 || processor > 1 || listed[processor] < 0) return 1002;
    *mask = listed[processor] ? (1 << 1) | 1 : 1;    /* APSS always; MPSS when listed */
    return DCI_NO_ERROR;
}

static int modem(int client, unsigned char *req, int n, unsigned char *buf, int cap, void (*reply)(unsigned char *, int, void *), void *cookie) {
    assert(client == 5 && n == 4 && cap >= 16);
    memcpy(asked[sends++ % 16], req, 4);
    int said = req[1] == 0x13 ? said13 : said3e;
    if (said != DCI_NO_ERROR || mute) return said;
    memset(buf, 0, 16);
    memcpy(buf, req, 4);
    reply(buf, 16, cookie);
    return DCI_NO_ERROR;
}

static int failures;
static void check(int ok, const char *what) { printf("%s %s\n", ok ? "ok  " : "FAIL", what); if (!ok) failures++; }

static void reset(int soc, int external, int a, int b) {
    listed[0] = soc;
    listed[1] = external;
    said13 = a;
    said3e = b;
    mute = 0;
    sends = 0;
    modem_diag = MODEM_UNKNOWN;
    probe_ms = 0;
    probe_said[0] = probe_said[1] = 0;
    probe_dci[0] = probe_dci[1] = -1;
    n_logs = 0;
}

/* The "stats" line for SIM 1, with what follows "\"modem_diag\":" cut at the next comma. */
static void stats_has(const char *expected, const char *what) {
    static char text[16384];
    int n = write_stats(text, sizeof text, 1);
    assert(n > 0);
    check(strstr(text, expected) != NULL, what);
    if (!strstr(text, expected)) printf("     %.*s\n", 200, strstr(text, "\"modem_diag\"") ? strstr(text, "\"modem_diag\"") : text);
}

int main(void) {
    dci_send = modem;
    diag.peripherals = dci_list;
    sources[SOC].client = 5;
    sources[SOC].open = 1;

    /* The phone seen: no modem in the DCI list, every modem command refused by the driver (1007). */
    reset(0, -1, 1007, 1007);
    modem_probe();
    check(modem_diag == MODEM_ABSENT, "no modem listed, both queries refused: absent");
    check(sends == 2 && !memcmp(asked[0], "\x4B\x13\x01\x00", 4) && !memcmp(asked[1], "\x4B\x3E\x01\x00", 4),
          "the query goes on 0x13, then on 0x3E");
    check(probe_said[0] == 1007 && probe_said[1] == 1007 && probe_dci[0] == 0 && probe_dci[1] == -1, "the answers are kept");
    stats_has("\"modem_diag\":\"absent\",\"probe\":[1007,1007],\"dci_modem\":[0,-1]", "stats: absent, with the answers");
    check(probe_ms > 0, "the probe time is kept");

    /* A log arriving later outweighs the probe. */
    n_logs = 3;
    stats_has("\"modem_diag\":\"joined\"", "a log came: joined, whatever the probe said");
    n_logs = 0;

    /* The modem joins later: the next probe sees the query accepted. */
    said13 = DCI_NO_ERROR;
    sends = 0;
    modem_probe();
    check(modem_diag == MODEM_JOINED && sends == 1, "a later probe, query accepted on 0x13: joined, 0x3E not asked");
    check(probe_said[0] == DCI_NO_ERROR && probe_said[1] == 0, "0x3E left unsent");
    sends = 0;
    modem_probe();
    check(sends == 0, "joined: no more probes");

    /* An ordinary phone: the modem listed and the query answered. */
    reset(1, -1, DCI_NO_ERROR, 1007);
    modem_probe();
    check(modem_diag == MODEM_JOINED, "modem listed, query accepted: joined");

    /* A modem whose file system is on the alternate subsystem. */
    reset(1, -1, 1007, DCI_NO_ERROR);
    modem_probe();
    check(modem_diag == MODEM_JOINED && sends == 2, "0x13 refused, 0x3E accepted: joined");

    /* Accepted but never answered: the driver still holds the command, so the modem registered it. */
    reset(0, -1, DCI_NO_ERROR, DCI_NO_ERROR);
    mute = 1;
    modem_probe();
    check(modem_diag == MODEM_JOINED, "accepted without an answer: joined");

    /* Refused, but the DCI list names a modem: not enough to say absent. */
    reset(1, -1, 1007, 1007);
    modem_probe();
    check(modem_diag == MODEM_UNKNOWN, "queries refused but a modem listed (SoC): unknown");
    reset(0, 1, 1007, 1007);
    modem_probe();
    check(modem_diag == MODEM_UNKNOWN, "queries refused but a modem listed (external): unknown");

    /* Another error than 1007 counts as a refusal too (the library may report its own code). */
    reset(0, -1, 1006, 1006);
    modem_probe();
    check(modem_diag == MODEM_ABSENT, "no modem listed, both refused with 1006: absent");

    /* A library that cannot give the list at all: the refusal alone is not enough. */
    reset(-1, -1, 1007, 1007);
    modem_probe();
    check(modem_diag == MODEM_UNKNOWN, "no list from the library, both refused: unknown");

    /* Not over DCI: nothing is probed. */
    reset(0, -1, 1007, 1007);
    md_only = 1;
    modem_probe();
    check(sends == 0 && modem_diag == MODEM_UNKNOWN, "memory-device route alone: no probe, unknown");
    md_only = 0;
    dci_send = NULL;
    modem_probe();
    check(sends == 0 && modem_diag == MODEM_UNKNOWN, "no DCI client: no probe, unknown");
    stats_has("\"modem_diag\":\"unknown\",\"probe\":[0,0]", "stats: unknown before any probe");

    printf(failures ? "%d FAILED\n" : "all passed\n", failures);
    return failures != 0;
}
