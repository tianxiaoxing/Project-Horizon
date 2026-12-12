/* HNR platform backend for nx-hbmenu 3.6.1. See LICENSE.md for upstream code. */
#include <stdint.h>
#include <stddef.h>
#include <stdbool.h>
#include <stdarg.h>
#include <string.h>

#define WIDTH 1280
#define HEIGHT 720
#define MAX_ENTRIES 12
#define MAX_TEXT 32
#define NAME_BYTES 96
enum { LEFT=1, RIGHT=2, UP=4, DOWN=8, CONFIRM=16 };
typedef uint32_t u32;
typedef struct { uint8_t r,g,b,a; } color_t;
typedef struct { int x,y,font,width; color_t color; char string[128]; } Caption;
typedef struct {
    uint32_t signature;
    int count, selected, keys, touch;
    uint32_t presented;
    int focus, launch;
    char names[MAX_ENTRIES][NAME_BYTES];
    int captions;
    Caption caption[MAX_TEXT];
    uint32_t artwork;
} Packet;
_Static_assert(sizeof(Packet) <= 8192, "header overlaps framebuffer");
static Packet *packet;
static color_t (*pixels)[WIDTH];
static color_t MakeColor(int r,int g,int b,int a) { return (color_t){r,g,b,a}; }
static void DrawPixelRaw(unsigned x,unsigned y,color_t c) {
    if (x<WIDTH && y<HEIGHT) pixels[y][x]=c;
}
static void Draw4PixelsRaw(unsigned x,unsigned y,color_t c) {
    for (unsigned i=0;i<4;i++) DrawPixelRaw(x+i,y,c);
}
static color_t FetchPixelColor(unsigned x,unsigned y) { return pixels[y][x]; }
static void DrawPixel(unsigned x,unsigned y,color_t s) {
    if (x>=WIDTH || y>=HEIGHT) return;
    if (s.a==255) { pixels[y][x]=s; return; }
    color_t d=pixels[y][x];
    unsigned t=255-s.a;
    pixels[y][x]=MakeColor((d.r*t+s.r*s.a)/255,(d.g*t+s.g*s.a)/255,(d.b*t+s.b*s.a)/255,255);
}
static void DrawTextTruncate(int font,int x,int y,color_t color,const char *s,int width,const char *ellipsis) {
    (void)ellipsis;
    if (packet->captions>=MAX_TEXT) return;
    Caption *c=&packet->caption[packet->captions++];
    c->x=x; c->y=y; c->font=font; c->width=width; c->color=color;
    unsigned i=0;
    for (;i+1<sizeof(c->string) && s[i];i++) c->string[i]=s[i];
    c->string[i]=0;
}
static void DrawText(int f,int x,int y,color_t c,const char *s) { DrawTextTruncate(f,x,y,c,s,1200,""); }
// Only the two %s format strings used by the upstream tile renderer.
static int tileFormat(char *out,size_t size,const char *fmt,...) {
    va_list ap; va_start(ap,fmt);
    size_t n=0;
    for (;*fmt && n+1<size;fmt++) {
        if (*fmt=='%' && fmt[1]=='s') {
            fmt++;
            const char *s=va_arg(ap,const char*);
            while (*s && n+1<size) out[n++]=*s++;
        } else out[n++]=*fmt;
    }
    va_end(ap); out[n]=0; return n;
}
#define snprintf tileFormat
#define fabs __builtin_fabs
#define fmax __builtin_fmax
static double fmod(double x,double y) { return x-(int)(x/y)*y; }
static float clamp(float x,float lo,float hi) { return x<lo?lo:x>hi?hi:x; }
static float approxSin(float x) {
    x=fmod(x,6.28318530718)-3.14159265359;
    return 1.27323954*x-0.405284735*x*__builtin_fabsf(x);
}

enum {ThemeLayoutId_MenuList,ThemeLayoutId_MenuListIcon,ThemeLayoutId_MenuListName,
      ThemeLayoutId_MenuActiveEntryIcon,ThemeLayoutId_MenuActiveEntryName,
      ThemeLayoutId_MenuActiveEntryAuthor,ThemeLayoutId_MenuActiveEntryVersion,
      ThemeLayoutId_MenuActiveEntryRecompileWarning};
typedef struct {bool visible; int posStart[2],size[2],font;} ThemeLayoutObject;
static struct {
    color_t borderColor,highlightColor,highlightGradientEdgeColor,borderTextColor,textColor,attentionTextColor;
    ThemeLayoutObject layoutObjects[8];
    char labelStarOnText[8];
    bool enableWaveBlending;
} themeCurrent;
enum {ENTRY_TYPE_FILE,ENTRY_TYPE_FOLDER,ENTRY_TYPE_THEME};
enum {IMAGE_MODE_RGB24,IMAGE_MODE_RGBA32};
typedef int ImageMode;
typedef struct menuEntry_s {
    int type,index,abi_revision;
    bool starred;
    const char *name,*author,*version,*path;
    const uint8_t *icon_gfx_small,*icon_gfx;
    struct menuEntry_s *next;
} menuEntry_s;
typedef struct {int curEntry,nEntries; menuEntry_s *firstEntry;} menu_s;
static menu_s current;
static menuEntry_s items[MAX_ENTRIES];
static menu_s *menuGetCurrent(void) {return &current;}
static bool menuIsMsgBoxOpen(void) {return false;}
static void menuCloseMsgBox(void) {}
static void launchMenuEntry(menuEntry_s *entry) {packet->launch=entry->index;}
static void menuScan(const char *path) {(void)path;} // The HNR catalogue is flat.
static void launchApplyThemeTask(menuEntry_s *e) {(void)e;}
enum {HBMENU_DEFAULT,HBMENU_NETLOADER_ACTIVE,HBMENU_THEME_MENU};
static const int hbmenu_state=HBMENU_DEFAULT;
#define NRO_ABI_CURRENT_REVISION 1
enum {StrId_AppInfo_Author,StrId_AppInfo_Version,StrId_RecompileWarning};
static const char *textGetString(int id) { return id==StrId_AppInfo_Author?"作者":"版本"; }
extern __attribute__((visibility("hidden"))) const uint8_t menuIcon[],menuLogo[];
static uint8_t iconSmall[140*140*3];
static const uint8_t *invalid_icon_small,*invalid_icon_large;
static const uint8_t *folder_icon_small,*folder_icon_large,*theme_icon_small,*theme_icon_large;
static double menuTimer;

#include "upstream-menu.inc"

#define HidNpadButton_AnyLeft LEFT
#define HidNpadButton_AnyRight RIGHT
#define HidNpadButton_AnyUp UP
#define HidNpadButton_AnyDown DOWN
#define HidNpadButton_ZL 0
#define HidNpadButton_ZR 0
static void update(int down) {
    menu_s *menu=&current;
    const int entries_count=7;
    if (down & CONFIRM) menuHandleAButton();
#include "upstream-input.inc"
}
static void initTheme(void) {
    themeCurrent.borderColor=MakeColor(255,255,255,255);
    themeCurrent.highlightColor=MakeColor(52,176,223,255);
    themeCurrent.highlightGradientEdgeColor=MakeColor(0,90,142,255);
    themeCurrent.textColor=themeCurrent.borderTextColor=MakeColor(36,48,57,255);
    ThemeLayoutObject *l=themeCurrent.layoutObjects;
    l[ThemeLayoutId_MenuList]=(ThemeLayoutObject){true,{29,475},{140,172},0};
    l[ThemeLayoutId_MenuListIcon]=(ThemeLayoutObject){true,{0,32},{140,140},0};
    l[ThemeLayoutId_MenuListName]=(ThemeLayoutObject){true,{4,23},{133,0},18};
    l[ThemeLayoutId_MenuActiveEntryIcon]=(ThemeLayoutObject){true,{117,110},{256,256},0};
    l[ThemeLayoutId_MenuActiveEntryName]=(ThemeLayoutObject){true,{490,184},{670,0},40};
    for(int y=0;y<140;y++) for(int x=0;x<140;x++)
        for(int c=0;c<3;c++) iconSmall[(y*140+x)*3+c]=menuIcon[((y*256/140)*256+x*256/140)*3+c];
    invalid_icon_small=iconSmall;
    invalid_icon_large=menuIcon;
}
int main(uint64_t config,uint64_t handle,void *exchange) {
    (void)config; (void)handle;
    if (!exchange) return 1;
    packet=exchange;
    if(packet->signature!=0x48424d31 || packet->count<0 || packet->count>MAX_ENTRIES) return 2;
    pixels=(void*)((uint8_t*)exchange+8192);
    current.nEntries=packet->count;
    current.curEntry=packet->selected;
    if(current.curEntry<0 || current.curEntry>=current.nEntries) current.curEntry=0;
    current.firstEntry=items;
    for(int i=0;i<current.nEntries;i++) {
        packet->names[i][NAME_BYTES-1]=0;
        uint8_t *art=(uint8_t*)pixels+WIDTH*HEIGHT*4+i*262144;
        bool have_art=(packet->artwork & (1u<<i))!=0;
        items[i]=(menuEntry_s){.index=i,.name=packet->names[i],.author="HNR",.version="",.abi_revision=1,
            .icon_gfx=have_art?art:NULL,.icon_gfx_small=have_art?art+256*256*3:NULL,
            .next=i+1<current.nEntries?&items[i+1]:NULL};
    }
    if(packet->touch>=0 && packet->touch<current.nEntries) current.curEntry=packet->touch;
    packet->launch=-1;
    update(packet->keys);
    packet->focus=current.curEntry;
    packet->captions=0;
    initTheme();
    color_t bg=MakeColor(241,245,247,255);
    for(int y=0;y<HEIGHT;y++) for(int x=0;x<WIDTH;x++) pixels[y][x]=bg;
    color_t wave=MakeColor(106,195,227,255);
    computeFrontGradient(wave,235);
    drawWave(0,0,MakeColor(186,224,238,255),268,0.4,3.5);
    drawWave(1,0,MakeColor(143,210,232,255),250,0.9,4.5);
    drawWave(2,0,wave,235,1.2,4.0);
    drawImage(30,15,140,60,menuLogo,IMAGE_MODE_RGBA32);
    DrawText(20,184,55,themeCurrent.textColor,"3.6.1  /  HNR");
    int start=current.curEntry>=7?current.curEntry-6:0;
    for(int i=start;i<current.nEntries && i<start+7;i++)
        drawEntry(&items[i],29+(i-start)*170,i==current.curEntry);
    if(!current.nEntries) DrawText(32,117,185,themeCurrent.textColor,"程序库为空");
    DrawText(22,490,235,themeCurrent.textColor,"HNR 程序库");
    DrawText(19,30,691,themeCurrent.textColor,"左右选择     A 启动");
    packet->presented=0x46524d31;
    return 0;
}
