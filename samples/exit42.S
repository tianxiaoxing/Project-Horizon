// SPDX-License-Identifier: MIT
// Source corresponding to the two instruction words at fixture offset 0x80.
// Custom HNR fixture entry contract; not linked against libnx or general NRO ABI.
.text
.global hnr_fixture_entry
hnr_fixture_entry:
 movz x0, #42
 svc #7
