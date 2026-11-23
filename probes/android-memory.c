// SPDX-License-Identifier: MIT
// Android-only future probe. Never executes supplied guest code; no RWX mapping.
#include <sys/mman.h>
#include <unistd.h>
#include <stdio.h>
#include <errno.h>
int main(void) {
 long page=sysconf(_SC_PAGESIZE);
 if(page<=0)return 2;
 void *p=mmap(0,(size_t)page,PROT_READ|PROT_WRITE,MAP_PRIVATE|MAP_ANONYMOUS,-1,0);
 if(p==MAP_FAILED){printf("mmap errno=%d\n",errno);return 3;}
 // No code is written or called. Successful RX protection does NOT prove NCE.
 int rx=mprotect(p,(size_t)page,PROT_READ|PROT_EXEC);int err=rx?errno:0;
 printf("page=%ld pointer_bits=%zu rw_to_rx=%d errno=%d native_execution_tested=false\n",page,sizeof(void*)*8,rx,err);
 munmap(p,(size_t)page);return rx?4:0;
}
