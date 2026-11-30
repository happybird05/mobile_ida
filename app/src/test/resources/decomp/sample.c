#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#define NI __attribute__((noinline))

NI int add(int a, int b) { return a + b; }
NI int max3(int a, int b, int c) { int m = a; if (b > m) m = b; if (c > m) m = c; return m; }
NI int sum_to(int n) { int s = 0; for (int i = 1; i <= n; i++) s += i; return s; }
NI int fact(int n) { if (n <= 1) return 1; return n * fact(n - 1); }
NI int collatz(unsigned n) { int steps = 0; while (n != 1) { if (n & 1) n = 3 * n + 1; else n >>= 1; steps++; } return steps; }
NI size_t my_strlen(const char *s) { size_t n = 0; while (s[n]) n++; return n; }
NI void greet(const char *name) { printf("Hello, %s!\n", name); }
NI int classify(int x) { if (x < 0) return -1; if (x == 0) return 0; return x > 100 ? 2 : 1; }
NI int count_char(const char *s, char c) { int k = 0; for (; *s; s++) if (*s == c) k++; return k; }
NI void fill(int *arr, int n) { for (int i = 0; i < n; i++) arr[i] = i * i; }
NI int use_buf(const char *src) { char buf[32]; strncpy(buf, src, 31); buf[31] = 0; return (int)strlen(buf); }
NI int divmod(int a, int b) { if (b == 0) return -1; return a / b + a % b; }
NI int dayval(int d) { switch (d) { case 1: return 10; case 2: return 25; case 3: return 7; case 4: return 99; case 5: return 3; case 6: return 14; default: return -1; } }
NI const char *name_of(int d) { switch (d) { case 0: return "zero"; case 1: return "one"; case 2: return "two"; case 3: return "three"; case 4: return "four"; default: return "many"; } }
NI int vm_run(const unsigned char *code, int n) { int acc = 0; for (int pc = 0; pc < n; pc++) { switch (code[pc]) { case 0: acc += 1; break; case 1: acc -= 1; break; case 2: acc *= 2; break; case 3: acc ^= 0x55; break; case 4: acc = -acc; break; case 5: acc <<= 1; break; default: return -acc; } } return acc; }
int main(int argc, char **argv) {
    if (argc < 2) { puts("usage: prog <name>"); return 1; }
    greet(argv[1]);
    printf("%d %d %d\n", sum_to(10), fact(5), add(2, 3));
    return max3(argc, collatz(27), classify(argc)) + count_char(argv[1], 'a');
}
