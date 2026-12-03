#define _GNU_SOURCE

#include <dlfcn.h>
#include <errno.h>
#include <limits.h>
#include <netinet/in.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/sysmacros.h>
#include <unistd.h>

#define WATT_PROXY_PORT 26561

static const char app_dir[] = "/opt/horizon-watt/app/";
static const char accelerator[] = "modules/Accelerator/Steam++.Accelerator";
static const char loader_suffix[] = "/lib/arm64/libproot-loader.so";
static char host_app[PATH_MAX];
static int (*next_stat)(const char *, struct stat *);
static int (*next_execv)(const char *, char *const[]);
static int (*next_execve)(const char *, char *const[], char *const[]);

// Process.Start can call execve after fork. Resolve its loader symbols before .NET starts threads.
__attribute__((constructor)) static void initialize_watt_paths(void) {
    const char *host = getenv("HORIZON_WATT_HOST_APP");
    if (host && host[0] == '/' && strlen(host) < sizeof(host_app)) strcpy(host_app, host);
    next_stat = dlsym(RTLD_NEXT, "stat");
    next_execv = dlsym(RTLD_NEXT, "execv");
    next_execve = dlsym(RTLD_NEXT, "execve");
}

static const char *android_data_tail(const char *path) {
    static const char legacy[] = "/data/data/";
    static const char current[] = "/data/user/0/";
    if (strncmp(path, legacy, sizeof(legacy) - 1) == 0) return path + sizeof(legacy) - 1;
    if (strncmp(path, current, sizeof(current) - 1) == 0) return path + sizeof(current) - 1;
    return NULL;
}

static const char *watt_app_relative_path(const char *path) {
    const char *host = host_app;
    const char *name = NULL;
    if (strncmp(path, app_dir, sizeof(app_dir) - 1) == 0) {
        name = path + sizeof(app_dir) - 1;
    } else if (host[0] == '/') {
        const char *path_tail = android_data_tail(path);
        const char *host_tail = android_data_tail(host);
        if (path_tail && host_tail) {
            path = path_tail;
            host = host_tail;
        }
        size_t size = strlen(host);
        if (strncmp(path, host, size) == 0 && path[size] == '/') name = path + size + 1;
    }
    return name;
}

static const char *watt_executable_name(const char *path) {
    const char *name = watt_app_relative_path(path);
    return name && (strcmp(name, "Steam++") == 0 || strcmp(name, accelerator) == 0) ? name : NULL;
}

static int verified_guest_file(const char *name, char guest[PATH_MAX]) {
    if (!host_app[0] || !next_stat) return 0;
    size_t app_length = strlen(host_app), name_length = strlen(name);
    if (app_length + name_length + 2 > PATH_MAX || sizeof(app_dir) + name_length > PATH_MAX) return 0;

    char installed[PATH_MAX];
    memcpy(installed, host_app, app_length);
    installed[app_length] = '/';
    memcpy(installed + app_length + 1, name, name_length + 1);
    memcpy(guest, app_dir, sizeof(app_dir) - 1);
    memcpy(guest + sizeof(app_dir) - 1, name, name_length + 1);

    struct stat installed_status, guest_status;
    int saved_errno = errno;
    int verified = next_stat(installed, &installed_status) == 0 && next_stat(guest, &guest_status) == 0 &&
                   S_ISREG(installed_status.st_mode) && S_ISREG(guest_status.st_mode) &&
                   installed_status.st_dev == guest_status.st_dev && installed_status.st_ino == guest_status.st_ino;
    errno = saved_errno;
    return verified;
}

static const char *verified_executable_path(const char *path, char guest[PATH_MAX]) {
    if (path[0] != '/' || strncmp(path, app_dir, sizeof(app_dir) - 1) == 0) return path;
    const char *name = watt_executable_name(path);
    return name && verified_guest_file(name, guest) ? guest : path;
}

// .NET matches /proc/<pid>/exe against the pathname of the executable mapping.
// PRoot can return its loader instead. Recover only Watt files that really map the process.
static int mapped_executable(const char *path, char result[PATH_MAX]) {
    long pid;
    int end = 0;
    if (strcmp(path, "/proc/self/exe") == 0) {
        pid = getpid();
    } else if (sscanf(path, "/proc/%ld/exe%n", &pid, &end) != 1 ||
               end == 0 || path[end] != '\0' || pid <= 0) {
        return 0;
    }

    char maps_path[64];
    snprintf(maps_path, sizeof(maps_path), "/proc/%ld/maps", pid);
    FILE *maps = fopen(maps_path, "r");
    if (!maps) return 0;

    int found = 0;
    char line[PATH_MAX + 128];
    while (fgets(line, sizeof(line), maps)) {
        char permissions[5];
        unsigned long long offset, inode;
        unsigned int device_major, device_minor;
        int file_start = 0;
        if (sscanf(line, "%*s %4s %llx %x:%x %llu %n", permissions, &offset,
                   &device_major, &device_minor, &inode, &file_start) != 5 ||
            permissions[2] != 'x' || offset != 0 || !file_start) continue;

        char *file = line + file_start;
        size_t length = strcspn(file, "\n");
        if (length >= PATH_MAX || file[length] != '\n') continue;
        file[length] = '\0';
        const char *name = watt_executable_name(file);
        if (!name) continue;

        // Android may report either primary-user alias for the same APK-private file.
        // Check the installed path but return the spelling used in the kernel mapping.
        char installed[PATH_MAX];
        const char *verify = file;
        if (host_app[0]) {
            int size = snprintf(installed, sizeof(installed), "%s/%s", host_app, name);
            if (size < 0 || (size_t)size >= sizeof(installed)) continue;
            verify = installed;
        }
        struct stat status;
        if (!next_stat || next_stat(verify, &status) != 0 || !S_ISREG(status.st_mode) ||
            status.st_ino != inode || major(status.st_dev) != device_major ||
            minor(status.st_dev) != device_minor) continue;
        memcpy(result, file, length + 1);
        found = 1;
        break;
    }
    fclose(maps);
    return found;
}

ssize_t readlink(const char *path, char *buffer, size_t capacity) {
    ssize_t (*original)(const char *, char *, size_t) = dlsym(RTLD_NEXT, "readlink");
    if (!original) {
        errno = ENOSYS;
        return -1;
    }
    ssize_t size = original(path, buffer, capacity);
    if (size <= 0) return size;

    size_t suffix = sizeof(loader_suffix) - 1;
    int loader = size >= (ssize_t)suffix && memcmp(buffer + size - suffix, loader_suffix, suffix) == 0;
    char file[PATH_MAX];
    if (!loader) {
        if ((size_t)size >= sizeof(file)) return size;
        memcpy(file, buffer, (size_t)size);
        file[size] = '\0';
        if (!watt_executable_name(file)) return size;
    }

    int saved_errno = errno;
    if (mapped_executable(path, file)) {
        size_t length = strlen(file);
        if (length > capacity) length = capacity;
        memcpy(buffer, file, length);
        size = (ssize_t)length;
    }
    errno = saved_errno;
    return size;
}

char *realpath(const char *path, char *resolved) {
    char *(*original)(const char *, char *) = dlsym(RTLD_NEXT, "realpath");
    if (!original) {
        errno = ENOSYS;
        return NULL;
    }
    if (strcmp(path, "/proc/self/exe") == 0) {
        int saved_errno = errno;
        char file[PATH_MAX];
        if (mapped_executable(path, file)) {
            errno = saved_errno;
            if (!resolved) return strdup(file);
            return strcpy(resolved, file);
        }
        errno = saved_errno;
    }
    return original(path, resolved);
}

static int watt_process(void) {
    const char *name = program_invocation_short_name;
    if (name && (strcmp(name, "Steam++") == 0 ||
                 strcmp(name, "Steam++.Accelerator") == 0)) return 1;

    char file[PATH_MAX];
    return mapped_executable("/proc/self/exe", file);
}

// .NET and its shell helper probe the same physical path before starting the accelerator.
int stat(const char *path, struct stat *status) {
    int (*original)(const char *, struct stat *) = next_stat;
    if (!original) original = dlsym(RTLD_NEXT, "stat");
    if (!original) {
        errno = ENOSYS;
        return -1;
    }
    char guest[PATH_MAX];
    return original(verified_executable_path(path, guest), status);
}

int stat64(const char *path, struct stat64 *status) {
    int (*original)(const char *, struct stat64 *) = dlsym(RTLD_NEXT, "stat64");
    if (!original) {
        errno = ENOSYS;
        return -1;
    }
    char guest[PATH_MAX];
    return original(verified_executable_path(path, guest), status);
}

int lstat(const char *path, struct stat *status) {
    int (*original)(const char *, struct stat *) = dlsym(RTLD_NEXT, "lstat");
    if (!original) {
        errno = ENOSYS;
        return -1;
    }
    char guest[PATH_MAX];
    return original(verified_executable_path(path, guest), status);
}

int lstat64(const char *path, struct stat64 *status) {
    int (*original)(const char *, struct stat64 *) = dlsym(RTLD_NEXT, "lstat64");
    if (!original) {
        errno = ENOSYS;
        return -1;
    }
    char guest[PATH_MAX];
    return original(verified_executable_path(path, guest), status);
}

int access(const char *path, int mode) {
    int (*original)(const char *, int) = dlsym(RTLD_NEXT, "access");
    if (!original) {
        errno = ENOSYS;
        return -1;
    }
    char guest[PATH_MAX];
    return original(verified_executable_path(path, guest), mode);
}

int faccessat(int dirfd, const char *path, int mode, int flags) {
    int (*original)(int, const char *, int, int) = dlsym(RTLD_NEXT, "faccessat");
    if (!original) {
        errno = ENOSYS;
        return -1;
    }
    char guest[PATH_MAX];
    return original(dirfd, verified_executable_path(path, guest), mode, flags);
}

int execv(const char *path, char *const argv[]) {
    if (!next_execv) {
        errno = ENOSYS;
        return -1;
    }
    char guest[PATH_MAX];
    return next_execv(verified_executable_path(path, guest), argv);
}

int execve(const char *path, char *const argv[], char *const envp[]) {
    if (!next_execve) {
        errno = ENOSYS;
        return -1;
    }
    char guest[PATH_MAX];
    return next_execve(verified_executable_path(path, guest), argv, envp);
}

void *dlopen(const char *filename, int flags) {
    void *(*original)(const char *, int) = dlsym(RTLD_NEXT, "dlopen");
    if (!original) {
        errno = ENOSYS;
        return NULL;
    }
    if (!filename || filename[0] != '/' || strncmp(filename, app_dir, sizeof(app_dir) - 1) == 0) {
        return original(filename, flags);
    }
    const char *name = watt_app_relative_path(filename);
    if (!name || (strcmp(name, "libe_sqlite3.so") != 0 && strcmp(name, "libSkiaSharp.so") != 0 &&
                  strcmp(name, "libHarfBuzzSharp.so") != 0) || !watt_process()) {
        return original(filename, flags);
    }

    // .NET's assembly-directory probing uses the physical executable path. Pass
    // the same packaged library to the loader through the guest's app directory.
    char guest[PATH_MAX];
    return original(verified_guest_file(name, guest) ? guest : filename, flags);
}

int bind(int fd, const struct sockaddr *address, socklen_t length) {
    int (*original)(int, const struct sockaddr *, socklen_t) = dlsym(RTLD_NEXT, "bind");
    if (!original) {
        errno = ENOSYS;
        return -1;
    }
    if (address && length >= sizeof(struct sockaddr_in) && address->sa_family == AF_INET) {
        struct sockaddr_in local = *(const struct sockaddr_in *)address;
        if (local.sin_port == htons(WATT_PROXY_PORT) || watt_process()) {
            local.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
            return original(fd, (const struct sockaddr *)&local, sizeof(local));
        }
    }
    if (address && length >= sizeof(struct sockaddr_in6) && address->sa_family == AF_INET6) {
        struct sockaddr_in6 local = *(const struct sockaddr_in6 *)address;
        if (local.sin6_port == htons(WATT_PROXY_PORT) || watt_process()) {
            const struct in6_addr loopback = IN6ADDR_LOOPBACK_INIT;
            local.sin6_addr = loopback;
            local.sin6_scope_id = 0;
            return original(fd, (const struct sockaddr *)&local, sizeof(local));
        }
    }
    return original(fd, address, length);
}
