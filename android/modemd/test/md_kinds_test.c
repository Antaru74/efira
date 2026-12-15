/*
 * md_kinds_test.c: the memory-device session's packet kind counts (diag_md.h) reach the helper after the stream falls
 * silent too, and after the kernel's own packets that are not the stream (its mask updates), which are counted as a
 * kind of their own. Build and run (in android/modemd):
 *   cc -w -I test/host -o /tmp/md_kinds_test test/md_kinds_test.c -lm && /tmp/md_kinds_test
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

static int failures;
static void check(int ok, const char *what) { printf("%s %s\n", ok ? "ok  " : "FAIL", what); if (!ok) failures++; }

/* The kind messages (8) waiting in the pipe: how many, and the total count of the last one's kinds. */
static int told(int fd, int *kinds, long *total) {
    uint8_t m[4 + MD_KINDS * MD_KIND_BYTES];
    int messages = 0;
    for (;;) {
        struct pollfd p = { fd, POLLIN, 0 };
        if (poll(&p, 1, 0) <= 0) break;
        if (read(fd, m, 4) != 4) break;
        int n = m[2] | m[3] << 8;
        assert(n <= (int)sizeof m - 4 && read(fd, m + 4, (size_t)n) == n);
        if (m[0] != 8) continue;
        messages++;
        *kinds = n / MD_KIND_BYTES;
        *total = 0;
        for (int i = 0; i < *kinds; i++) *total += le32(m + 4 + i * MD_KIND_BYTES + 8);
    }
    return messages;
}

int main(void) {
    struct sigaction sa;
    memset(&sa, 0, sizeof sa);
    sa.sa_handler = md_on_alarm;
    sigaction(SIGALRM, &sa, NULL);
    int stream[2], helper[2];
    assert(pipe(stream) == 0 && pipe(helper) == 0);
    int kinds = 0;
    long total = 0;

    /* The session's first packet goes out at once. */
    md_kind(helper[1], (const uint8_t *)"\x73", 1, (struct md_kind){ .command = 0x73 }, 0);
    md_kinds_due(helper[1]);
    check(told(helper[0], &kinds, &total) == 1 && kinds == 1 && total == 1, "the first packet: told at once");

    /* Three more right after it (0x73 again, 0x60, 0x82): not told yet, the counts are only a moment old. */
    md_kind(helper[1], (const uint8_t *)"\x73", 1, (struct md_kind){ .command = 0x73 }, 0);
    md_kind(helper[1], (const uint8_t *)"\x60", 1, (struct md_kind){ .command = 0x60 }, 0);
    md_kind(helper[1], (const uint8_t *)"\x82", 1, (struct md_kind){ .command = 0x82 }, 0);
    md_kinds_due(helper[1]);
    check(told(helper[0], &kinds, &total) == 0 && md_kinds_dirty, "three more within the interval: waiting");

    /* Then the stream is silent. The interval has passed; the read is bounded and its end tells the counts. */
    md_kinds_told = now_ms() - MD_KINDS_EVERY_MS - 1;
    check(md_pump(stream[0], helper[1], 100) == 0, "a silent stream: the bounded read ends");
    check(told(helper[0], &kinds, &total) == 1 && kinds == 3 && total == 4, "the counts after the silence: 3 kinds, 4 packets");
    check(!md_kinds_dirty, "nothing left untold");

    /* The kernel also sends a session packets that are not the stream (its mask updates, 0x2 and the like, whenever a
     * client changes masks); one of those ends the read too, and the counts are still told once due. */
    md_kind(helper[1], (const uint8_t *)"\x82", 1, (struct md_kind){ .command = 0x82 }, 0);
    md_kinds_told = now_ms() - MD_KINDS_EVERY_MS - 1;
    static const uint8_t masks_update[8] = { 0x02, 0, 0, 0, 0, 0, 0, 0 };
    assert(write(stream[1], masks_update, sizeof masks_update) == (ssize_t)sizeof masks_update);
    check(md_pump(stream[0], helper[1], 100) == 0, "a mask update from the kernel: the read ends");
    check(told(helper[0], &kinds, &total) == 1 && kinds == 4 && total == 6,
          "the counts are told after a packet that is not the stream, which is counted as a kind of its own");
    {
        /* As the debug archive lists them. */
        pthread_mutex_lock(&lock);
        memcpy(md_kinds_heard, md_kinds, sizeof md_kinds);
        md_kinds_heard_n = md_kinds_n;
        pthread_mutex_unlock(&lock);
        FILE *f = tmpfile();
        write_raws(fileno(f));
        static char raws[1 << 20];
        rewind(f);
        size_t got = fread(raws, 1, sizeof raws - 1, f);
        raws[got] = 0;
        fclose(f);
        const char *listed = strstr(raws, "\"md_kinds\":{");
        check(listed && strstr(listed, "\"- 73\":2,\"- 60\":1,\"- 82\":2,\"kernel 000002\":1}"), "raws: the kinds, the kernel's packet named by its type");
        if (listed) printf("     %.120s\n", listed);
    }

    /* Silence with nothing new: nothing more is told. */
    md_kinds_told = now_ms() - MD_KINDS_EVERY_MS - 1;
    check(md_pump(stream[0], helper[1], 100) == 0 && told(helper[0], &kinds, &total) == 0, "no change: no message");

    printf(failures ? "%d FAILED\n" : "all passed\n", failures);
    return failures != 0;
}
