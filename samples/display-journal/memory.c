// SPDX-License-Identifier: MIT
// The guest has no dynamically linked C library.
#include <stddef.h>
void* memcpy(void* dst, const void* src, size_t n) {
    unsigned char* d = dst;
    const unsigned char* s = src;
    for (size_t i = 0; i < n; ++i) d[i] = s[i];
    return dst;
}
void* memset(void* dst, int value, size_t n) {
    unsigned char* d = dst;
    for (size_t i = 0; i < n; ++i) d[i] = (unsigned char)value;
    return dst;
}
