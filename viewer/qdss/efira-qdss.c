/*
 * efira-qdss: an iPhone's baseband trace (from a sysdiagnose) through the DIAG helper's own readers, for efira.app/mlog.
 *
 * An iPhone with a Qualcomm modem and Apple's «Baseband» logging profile keeps the modem's DIAG trace in the
 * sysdiagnose under logs/Baseband/log-bb-…-qdss/ (1 MB chunks of CoreSight frames). The page takes the DIAG packets out
 * of it in the browser (view.js, `iphoneTrace`) and sends only them:
 *
 *   "EFIRADG1" [u32 meta length][meta: JSON] then [u32 length][one DIAG packet as the modem wrote it]…
 *
 * (the meta is the service's to read; skipped here). Each packet goes through md_packet() of diag_md.h — the same
 * path a memory-device session takes on a phone: the 0x98 header names the SIM, 0x10 logs and 0x60 events are handed
 * on, an enciphered 0x9E log is not. The helper's clock is the modem's: the time of the last log.
 *
 * Out, one line each, as the app would have asked the helper live once a second of the modem's time:
 *   S <sim> <ms> <the helper's "stats" reply for that SIM>
 *   L <the helper's "l3" reply: the signalling kept since the last one>
 *   C <sim> <ms> <payload of an LTE serving cell info log, 0xB0C2, in hex>  (the helper does not read it)
 *   Q <sim> <ms> <a QMI packet out of the iPhone's system log, in hex>  (a record [0xEF][u8 SIM][u64 ms][QMUX packet])
 *   T <sim> <ms> <from the phone> <a SIP message of iOS's IMS, its text in hex>  (a record [0xEC][SIM][u64 ms][dir][text])
 *   E <packets> <logs handed on> <of them out of time order> <QMI packets> <logs with the clock unset> <windows ended> <SIP>
 * A record [0xED] alone ends one sysdiagnose's trace window: several archives go in one after another.
 *
 * Build (Linux or macOS; build.sh does it beside the jar), with <modemd> the repository's android/modemd:
 *   cc -O2 -w -I <modemd> -I <modemd>/test/host -o efira-qdss efira-qdss.c -lm -lpthread
 * The helper's sources come from <modemd>; test/host gives what bionic has and a computer lacks.
 * glibc gives accept4, pipe2 and struct ucred only with _GNU_SOURCE (bionic always does): the server is Debian.
 */
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include <sys/socket.h>
#ifndef SOCK_CLOEXEC
#define SOCK_CLOEXEC 0
#endif
#ifndef SO_PEERCRED
#define SO_PEERCRED 0
struct ucred { int pid, uid, gid; };
#define accept4(a, b, c, d) accept(a, b, c)
#endif
#include <time.h>
#include <fcntl.h>
#include <unistd.h>
/* The helper's clock is the trace's: milliseconds since 1970 of the modem's last log, both for its ages and windows
 * (CLOCK_MONOTONIC) and for the times it stamps the signalling with (CLOCK_REALTIME). */
static long long trace_ms;
static int trace_clock(int id, struct timespec *t) { (void)id; t->tv_sec = trace_ms / 1000; t->tv_nsec = trace_ms % 1000 * 1000000; return 0; }
#define clock_gettime(id, t) trace_clock(id, t)
#define main helper_main
#include "efira-diagd.c"
#undef main
#undef clock_gettime

/* DIAG time: the upper 48 bits count 1.25 ms from the GPS epoch (1980-01-06), shown as UTC. */
#define GPS_EPOCH_MS 315964800000LL
#define UNSET_BEFORE_MS 1577836800000LL   /* 2020-01-01: a log stamped before it is from a clock not set */
static long long diag_ms(uint64_t ts) { return GPS_EPOCH_MS + (long long)((ts >> 16) * 5 / 4); }

static int handed[2];   /* md_packet writes what it hands on here, take_handed reads it */

/* What md_packet handed on, read back as the helper's own reader does (diag_md.h, md_reader). */
static void take_handed(void) {
    static uint8_t body[65536];
    uint8_t h[4];
    for (;;) {
        ssize_t got = read(handed[0], h, 4);
        if (got != 4) return;
        int n = h[2] | h[3] << 8, at = 0;
        while (at < n) {
            ssize_t r = read(handed[0], body + at, (size_t)(n - at));
            if (r <= 0) return;
            at += (int)r;
        }
        int sub = h[1] == 0 || h[1] == 3 ? 1 : h[1];
        if (sub > SIMS) continue;
        pthread_mutex_lock(&lock);
        if (h[0] == 1) decode_locked(sub, h[1] == 1 || h[1] == 2, body, n);
        else if (h[0] == 6) event_md_locked(sub, body, n);
        pthread_mutex_unlock(&lock);
    }
}

/* The signalling as it came, told in replies of L3_REPLY. Asked as soon as that many are waiting, not once a second:
 * the helper keeps L3_RING of them, and an attach writes more than that in a second of the modem's time (RRC, NAS and
 * the modem's events — the 17:22 SA archive 739 in one second). Asked once a second, the oldest were written over
 * before they were read, and the replies from a place written over gave the same oldest ones again. */
static uint32_t l3_since;
static void round_signalling(void) {
    while (l3_since < l3_seq) {
        fputs("L ", stdout);
        fflush(stdout);
        write_l3(1, l3_since);
        uint32_t next = l3_since + L3_REPLY;
        l3_since = next < l3_seq ? next : l3_seq;
    }
}

static void round_stats(void) {
    static char text[262144];
    for (int sim = 1; sim <= SIMS; sim++) {
        int n = write_stats(text, sizeof text, sim);
        if (n <= 0) continue;
        while (n > 0 && (text[n - 1] == '\n' || text[n - 1] == '\r')) n--;
        printf("S %d %lld %.*s\n", sim, trace_ms, n, text);
    }
    fflush(stdout);
}

static int read_full_stdin(uint8_t *p, size_t n) {
    size_t at = 0;
    while (at < n) {
        size_t r = fread(p + at, 1, n - at, stdin);
        if (r == 0) return -1;
        at += r;
    }
    return 0;
}

int main(void) {
    uint8_t magic[8], len4[4];
    if (read_full_stdin(magic, 8) || memcmp(magic, "EFIRADG1", 8)) { fprintf(stderr, "not an Efira DIAG trace\n"); return 2; }
    if (read_full_stdin(len4, 4)) return 2;
    uint32_t meta = le32(len4);
    for (uint32_t i = 0; i < meta; i++) if (getchar() == EOF) return 2;
    /* A pair of sockets with room for the longest packet: md_packet writes before anything reads. */
    if (socketpair(AF_UNIX, SOCK_STREAM, 0, handed)) return 3;
    int room = 4 << 20;
    setsockopt(handed[1], SOL_SOCKET, SO_SNDBUF, &room, sizeof room);
    setsockopt(handed[0], SOL_SOCKET, SO_RCVBUF, &room, sizeof room);
    fcntl(handed[0], F_SETFL, O_NONBLOCK);
    static uint8_t packet[1 << 20];
    long packets = 0, logs = 0, back = 0, qmi = 0, unset = 0, windows = 0, sip = 0;
    long long next_round = 0;
    while (read_full_stdin(len4, 4) == 0) {
        uint32_t n = le32(len4);
        if (n == 0 || n > sizeof packet || read_full_stdin(packet, n)) break;
        /* A QMI packet out of the iPhone's system log, not the modem's trace: [0xEF][u8 SIM][u64 ms since 1970][the QMUX
         * packet]. Handed on as it is, for the app's code (IphoneQmi.kt); the helper never sees it. */
        if (n >= 10 && packet[0] == 0xEF) {
            long long at = 0;
            for (int b = 7; b >= 0; b--) at = at << 8 | packet[2 + b];
            printf("Q %d %lld ", packet[1], at);
            for (uint32_t i = 10; i < n; i++) printf("%02x", packet[i]);
            putchar('\n');
            qmi++;
            continue;
        }
        /* A SIP message of iOS's own IMS out of the system log's SIP dump: [0xEC][u8 SIM][u64 ms since 1970][u8 from the
         * phone][the message as text]. Handed on as it is (IphoneTrace.kt makes it the modem's IMS SIP log, 0x156E). */
        if (n >= 11 && packet[0] == 0xEC) {
            long long at = 0;
            for (int b = 7; b >= 0; b--) at = at << 8 | packet[2 + b];
            printf("T %d %lld %d ", packet[1], at, packet[10]);
            for (uint32_t i = 11; i < n; i++) printf("%02x", packet[i]);
            putchar('\n');
            sip++;
            continue;
        }
        /* The end of one sysdiagnose's trace, before the next one's (the page glues several archives into one log): the
         * last second of this window is told, and the clock starts again with the next window's first log. */
        if (n == 1 && packet[0] == 0xED) {
            if (trace_ms) {
                round_signalling();
                round_stats();
            }
            trace_ms = 0;
            next_round = 0;
            windows++;
            continue;
        }
        packets++;
        /* The time of a log, behind a 0x98 header or not; a log stamped before the last one keeps the clock where it is. */
        const uint8_t *p = packet;
        uint32_t left = n;
        if (left >= 8 && p[0] == 0x98) { p += 8; left -= 8; }
        if (left >= 16 && p[0] == 0x10) {
            uint64_t ts = 0;
            for (int b = 0; b < 8; b++) ts |= (uint64_t)p[8 + b] << 8 * b;
            long long ms = diag_ms(ts);
            /* A modem whose clock is not set yet stamps its logs from the GPS epoch (1980): an iPhone's GPS-set trace
             * began with 512 of them, 15 s past 1980-01-06. Such a time never moves the clock; nor does one far ahead. */
            if (ms < UNSET_BEFORE_MS) unset++;
            else if (trace_ms == 0 || (ms >= trace_ms && ms - trace_ms < 600000)) trace_ms = ms;
            else if (ms < trace_ms) back++;
            logs++;
            /* LTE's serving cell info (B0C2): the cell's identity, network, tracking area and width, which the helper
             * does not read — on an iPhone nothing else names them while connected (no QMI; a SIB1 only when read). */
            if (le16(p + 6) == 0xB0C2 && left > 16) {
                int sim = p != packet ? (int)le32(packet + 4) : 1;
                printf("C %d %lld ", sim, ms);
                for (uint32_t i = 16; i < left; i++) printf("%02x", p[i]);
                putchar('\n');
            }
        }
        if (trace_ms == 0) continue;
        if (next_round == 0) next_round = trace_ms - trace_ms % 1000 + 1000;
        /* A round once a second of the modem's time, before the log that is past it. */
        while (trace_ms >= next_round) {
            long long now = trace_ms;
            trace_ms = next_round;
            round_signalling();
            round_stats();
            trace_ms = now;
            next_round += 1000;
        }
        md_packet(handed[1], packet, (int)n);
        take_handed();
        if (l3_seq - l3_since >= L3_REPLY) round_signalling();
    }
    /* The last window's last second, unless a [0xED] has told it already (the clock is then not set). */
    if (trace_ms) {
        round_signalling();
        round_stats();
    }
    printf("E %ld %ld %ld %ld %ld %ld %ld\n", packets, logs, back, qmi, unset, windows, sip);
    return 0;
}
