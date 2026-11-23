// SPDX-License-Identifier: MIT
#include <stdint.h>

typedef struct {
    uint32_t key;
    uint32_t flags;
    uint64_t value[2];
} ConfigEntry;

// The assembly entry checks the keys before calling this freestanding C function.
uint64_t hnr_boot_check(const volatile ConfigEntry* config) {
    return config[0].value[0] ^ config[1].value[0];
}
