// SPDX-License-Identifier: MIT
#include <stdint.h>
typedef struct { uint32_t x,y,w,h,color; } Rect;
typedef struct {
    uint32_t magic,width,height,count,bg;
    Rect shapes[16];
} Frame;

static const Rect walls[] = {
    {1,0,1,3,0}, {3,2,1,3,0}, {5,0,1,3,0}, {7,2,1,3,0}
};
static int passable(int x,int y) {
    if(x<0 || y<0 || x>=9 || y>=5) return 0;
    for(unsigned i=0;i<sizeof(walls)/sizeof(walls[0]);i++) {
        Rect r=walls[i];
        if ((unsigned)x>=r.x && (unsigned)x<r.x+r.w && (unsigned)y>=r.y && (unsigned)y<r.y+r.h) return 0;
    }
    return 1;
}
static void rect(Frame *f,int x,int y,int w,int h,uint32_t color) {
    f->shapes[f->count++]=(Rect){x,y,w,h,color};
}
static int present(Frame *f) {
    register uintptr_t x0 __asm__("x0")=(uintptr_t)f;
    register uintptr_t x1 __asm__("x1")=20+f->count*sizeof(Rect);
    __asm__ volatile("svc 0x7f02":"+r"(x0):"r"(x1):"memory");
    return x0;
}
static unsigned wait_button(void) {
    register unsigned result __asm__("w0");
    __asm__ volatile("svc 0x7f05":"=r"(result)::"memory");
    return result;
}
static int report(const char *s,unsigned size) {
    register uintptr_t x0 __asm__("x0")=(uintptr_t)s;
    register uintptr_t x1 __asm__("x1")=size;
    __asm__ volatile("svc 0x27":"+r"(x0):"r"(x1):"memory");
    return x0;
}
int main(void) {
    int x=0,y=0;
    for (;;) {
        Frame f={.magic=0x52464e48,.width=192,.height=108,.bg=0xff142737};
        rect(&f,6,4,180,100,0xff345368);
        for(unsigned i=0;i<sizeof(walls)/sizeof(walls[0]);i++) {
            Rect r=walls[i];
            rect(&f,6+20*r.x,4+20*r.y,20*r.w,20*r.h,0xff132b3d);
        }
        rect(&f,169,87,14,14,0xffffc358);
        rect(&f,173,91,6,6,0xff345368);
        rect(&f,9+x*20,7+y*20,14,14,0xff53dde8);
        rect(&f,12+x*20,10+y*20,5,4,0xffe6ffff);
        if(present(&f)) return 1;
        if(x==8 && y==4) {
            const char win[]="迷宫通关";
            return report(win,sizeof(win)-1);
        }
        unsigned key=wait_button();
        if(key & (32|1024)) {
            const char exit[]="已退出迷宫";
            return report(exit,sizeof(exit)-1);
        }
        int nx=x+!!(key&2)-!!(key&1), ny=y+!!(key&8)-!!(key&4);
        if(nx!=x && ny!=y) ny=y;
        if(passable(nx,ny)) {x=nx; y=ny;}
    }
}
