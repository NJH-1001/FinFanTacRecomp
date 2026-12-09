/* Host test for the Android stack-switching backend in psx_fiber.c.
 *
 * Build it with -D__ANDROID__ against the patched framework: the backend only
 * uses <stdint.h>/<stdlib.h> and inline assembly, so a Linux x86-64 or
 * aarch64 (qemu-user) build exercises the same switch code the APK runs.
 *
 *   cc -O2 -D__ANDROID__ -Ipsxrecomp/runtime/include \
 *      android/tests/fiber_switch_test.c psxrecomp/runtime/src/psx_fiber.c
 */
#include "psx_fiber.h"

#include <stdio.h>
#include <stdlib.h>

static psx_fiber_t s_main, s_a, s_b;
static volatile int s_steps;
static volatile double s_fp_seen;
static volatile int s_a_runs;

static double scale(double x) { return x * 1.5 + 1.0; }

static void fiber_a(void* arg)
{
    double acc = (double)(long)arg;   /* lives across switches */
    for (;;) {
        acc = scale(acc);
        s_fp_seen = acc;
        s_a_runs++;
        s_steps++;
        psx_fiber_switch(s_b);
    }
}

static void fiber_b(void* arg)
{
    long n = (long)arg;
    for (;;) {
        n++;
        s_steps += 10;
        psx_fiber_switch(s_steps > 500 ? s_main : s_a);
    }
}

static int fail(const char* what)
{
    fprintf(stderr, "FAIL: %s\n", what);
    return 1;
}

int main(void)
{
    volatile double kept_fp = 2.25;
    long kept_int = 12345;

    s_main = psx_fiber_convert_thread();
    s_a = psx_fiber_create(1u << 20, fiber_a, (void*)3L);
    s_b = psx_fiber_create(1u << 20, fiber_b, (void*)7L);
    if (!s_main || !s_a || !s_b) return fail("fiber creation");

    psx_fiber_switch(s_a);
    if (psx_fiber_current() != s_main) return fail("current fiber after return");
    if (s_steps != 506) return fail("first round step count");
    if (kept_fp != 2.25 || kept_int != 12345) return fail("caller state preserved");

    psx_fiber_switch(s_a);   /* resume both fibers where they yielded */
    if (s_steps != 517) return fail("second round step count");
    double expect = 3.0;
    for (int i = 0; i < s_a_runs; i++) expect = scale(expect);
    if (s_fp_seen != expect) return fail("fiber floating-point state");

    psx_fiber_destroy(s_a);
    psx_fiber_destroy(s_b);
    printf("PASS: fiber switch (%d steps)\n", s_steps);
    return 0;
}
