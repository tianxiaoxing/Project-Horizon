/* SPDX-License-Identifier: MIT */
typedef void *handle;
typedef unsigned long dword;
typedef unsigned long long wide;
typedef long long result;
typedef result (*window_proc)(handle, unsigned int, wide, result);

typedef struct {
    unsigned int size, style;
    window_proc procedure;
    int class_extra, window_extra;
    handle instance, icon, cursor, background;
    const char *menu_name, *class_name;
    handle small_icon;
} window_class;

typedef struct {
    handle window;
    unsigned int message;
    wide wparam;
    result lparam;
    dword time;
    long x, y;
    dword reserved;
} message;

typedef struct {
    dword packet;
    unsigned short buttons;
    unsigned char left_trigger, right_trigger;
    short left_x, left_y, right_x, right_y;
} controller_state;

__declspec(dllimport) handle GetModuleHandleA(const char *);
__declspec(dllimport) handle LoadLibraryA(const char *);
__declspec(dllimport) void *GetProcAddress(handle, const char *);
__declspec(dllimport) void Sleep(dword);
__declspec(dllimport) __declspec(noreturn) void ExitProcess(dword);
__declspec(dllimport) unsigned short RegisterClassExA(const window_class *);
__declspec(dllimport) handle LoadCursorA(handle, const char *);
__declspec(dllimport) handle CreateWindowExA(dword, const char *, const char *, dword,
    int, int, int, int, handle, handle, handle, void *);
__declspec(dllimport) int DestroyWindow(handle);
__declspec(dllimport) handle SetFocus(handle);
__declspec(dllimport) int SetWindowTextA(handle, const char *);
__declspec(dllimport) int wsprintfA(char *, const char *, ...);
__declspec(dllimport) result DefWindowProcA(handle, unsigned int, wide, result);
__declspec(dllimport) void PostQuitMessage(int);
__declspec(dllimport) int PeekMessageA(message *, handle, unsigned int, unsigned int, unsigned int);
__declspec(dllimport) int TranslateMessage(const message *);
__declspec(dllimport) result DispatchMessageA(const message *);

static handle status_line;
static unsigned int click_count;
static int exit_code;

static result handle_message(handle window, unsigned int event, wide first, result second) {
    char label[96];
    switch (event) {
        case 0x0002: /* WM_DESTROY */
            PostQuitMessage(exit_code);
            return 0;
        case 0x0111: /* WM_COMMAND from the two buttons */
            if ((first & 0xffff) == 1 || (first & 0xffff) == 2) {
                exit_code = (first & 0xffff) == 2 ? 7 : 0;
                DestroyWindow(window);
                return 0;
            }
            break;
        case 0x0100: /* WM_KEYDOWN */
            if (first == 27) {
                DestroyWindow(window);
                return 0;
            }
            wsprintfA(label, "Key received: 0x%02X", (unsigned int)first);
            SetWindowTextA(status_line, label);
            return 0;
        case 0x0201: /* WM_LBUTTONDOWN, including touch translated by Wine */
            SetFocus(window);
            wsprintfA(label, "Pointer presses: %u", ++click_count);
            SetWindowTextA(status_line, label);
            return 0;
    }
    return DefWindowProcA(window, event, first, second);
}

void horizon_pc37_entry(void) {
    const char *class_name = "HorizonWin64Sample";
    handle instance = GetModuleHandleA(0);
    window_class app = {
        sizeof(window_class), 0, handle_message, 0, 0, instance, 0,
        LoadCursorA(0, (const char *)32512), (handle)6, 0, class_name, 0,
    };
    if (!RegisterClassExA(&app)) ExitProcess(2);
    handle window = CreateWindowExA(0, class_name, "Project Horizon - Win64 test",
        0x10cf0000, 64, 72, 640, 360, 0, 0, instance, 0);
    if (!window) ExitProcess(2);
    CreateWindowExA(0, "STATIC", "Project Horizon Win64 sample", 0x50000000,
        24, 24, 250, 24, window, 0, instance, 0);
    CreateWindowExA(0, "STATIC", "Tap or click the blank area, press a key, or use a controller.", 0x50000000,
        24, 60, 440, 24, window, 0, instance, 0);
    status_line = CreateWindowExA(0, "STATIC", "Waiting for input", 0x50000000,
        24, 100, 330, 24, window, 0, instance, 0);
    if (!status_line) ExitProcess(2);
    CreateWindowExA(0, "BUTTON", "Exit", 0x50010000,
        24, 184, 110, 36, window, (handle)1, instance, 0);
    CreateWindowExA(0, "BUTTON", "Exit with error", 0x50010000,
        150, 184, 128, 36, window, (handle)2, instance, 0);
    SetFocus(window);

    handle xinput = LoadLibraryA("xinput1_4.dll");
    if (!xinput) xinput = LoadLibraryA("xinput1_3.dll");
    dword (*read_pad)(dword, controller_state *) = xinput ?
        (dword (*)(dword, controller_state *))GetProcAddress(xinput, "XInputGetState") : 0;
    unsigned short previous_buttons[4] = {0, 0, 0, 0};
    for (;;) {
        message event;
        while (PeekMessageA(&event, 0, 0, 0, 1)) {
            if (event.message == 0x0012) ExitProcess((dword)event.wparam);
            TranslateMessage(&event);
            DispatchMessageA(&event);
        }
        if (read_pad) {
            for (dword index = 0; index < 4; ++index) {
                controller_state state;
                unsigned short buttons = read_pad(index, &state) == 0 ? state.buttons : 0;
                if (buttons != previous_buttons[index]) {
                    char label[96];
                    previous_buttons[index] = buttons;
                    wsprintfA(label, "Controller %u buttons: 0x%04X", index + 1, (unsigned int)buttons);
                    SetWindowTextA(status_line, label);
                }
            }
        }
        Sleep(16);
    }
}
