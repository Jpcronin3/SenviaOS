/*
 * libsenviapty.so - Narrow, validated POSIX pseudoterminal JNI bridge for SenviaWorkspace.
 */
#define _GNU_SOURCE
#define _XOPEN_SOURCE 600
#define _DEFAULT_SOURCE

#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

#ifdef __ANDROID__
#include <jni.h>
#endif

int senvia_pty_spawn_raw(
        const char* executable,
        char* const argv[],
        char* const envp[],
        const char* cwd,
        int rows,
        int cols,
        int* out_pid) {
    if (!executable || executable[0] != '/' || !out_pid) {
        errno = EINVAL;
        return -1;
    }

    int master_fd = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (master_fd < 0) {
        return -1;
    }

    if (grantpt(master_fd) != 0 || unlockpt(master_fd) != 0) {
        close(master_fd);
        return -1;
    }

    char slave_name[128];
    if (ptsname_r(master_fd, slave_name, sizeof(slave_name)) != 0) {
        close(master_fd);
        return -1;
    }

    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short)(rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short)(cols > 0 ? cols : 80);
    (void)ioctl(master_fd, TIOCSWINSZ, &ws);

    pid_t pid = fork();
    if (pid < 0) {
        close(master_fd);
        return -1;
    }

    if (pid == 0) {
        close(master_fd);
        if (setsid() < 0) _exit(126);

        int slave_fd = open(slave_name, O_RDWR);
        if (slave_fd < 0) _exit(126);

#ifdef TIOCSCTTY
        (void)ioctl(slave_fd, TIOCSCTTY, 0);
#endif
        struct termios tio;
        if (tcgetattr(slave_fd, &tio) == 0) {
#ifdef IUTF8
            tio.c_iflag |= IUTF8;
#endif
            (void)tcsetattr(slave_fd, TCSANOW, &tio);
        }

        dup2(slave_fd, STDIN_FILENO);
        dup2(slave_fd, STDOUT_FILENO);
        dup2(slave_fd, STDERR_FILENO);
        if (slave_fd > STDERR_FILENO) close(slave_fd);

        if (cwd && cwd[0] == '/') (void)chdir(cwd);

        struct sigaction sa;
        memset(&sa, 0, sizeof(sa));
        sa.sa_handler = SIG_DFL;
        for (int sig = 1; sig < 32; ++sig) (void)sigaction(sig, &sa, NULL);

        execve(executable, argv, envp);
        _exit(127);
    }

    *out_pid = (int)pid;
    return master_fd;
}

int senvia_pty_resize_raw(int master_fd, int rows, int cols, int px_w, int px_h) {
    struct winsize ws;
    ws.ws_row = (unsigned short)(rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short)(cols > 0 ? cols : 80);
    ws.ws_xpixel = (unsigned short)(px_w >= 0 ? px_w : 0);
    ws.ws_ypixel = (unsigned short)(px_h >= 0 ? px_h : 0);
    return ioctl(master_fd, TIOCSWINSZ, &ws);
}

#ifdef __ANDROID__
JNIEXPORT jlong JNICALL
Java_com_senvia_workspace_terminal_PtyBridge_nativeCreate(
        JNIEnv* env, jclass clazz, jstring jExec, jobjectArray jArgv,
        jobjectArray jEnv, jstring jCwd, jint rows, jint cols) {
    (void)clazz;
    const char* exec_path = (*env)->GetStringUTFChars(env, jExec, NULL);
    const char* cwd_path = jCwd ? (*env)->GetStringUTFChars(env, jCwd, NULL) : NULL;

    jsize argc = jArgv ? (*env)->GetArrayLength(env, jArgv) : 0;
    char** argv = (char**)calloc((size_t)argc + 2, sizeof(char*));
    argv[0] = strdup(exec_path);
    for (jsize i = 0; i < argc; ++i) {
        jstring js = (jstring)(*env)->GetObjectArrayElement(env, jArgv, i);
        const char* cs = (*env)->GetStringUTFChars(env, js, NULL);
        argv[i + 1] = strdup(cs);
        (*env)->ReleaseStringUTFChars(env, js, cs);
        (*env)->DeleteLocalRef(env, js);
    }

    jsize envc = jEnv ? (*env)->GetArrayLength(env, jEnv) : 0;
    char** envp = (char**)calloc((size_t)envc + 1, sizeof(char*));
    for (jsize i = 0; i < envc; ++i) {
        jstring js = (jstring)(*env)->GetObjectArrayElement(env, jEnv, i);
        const char* cs = (*env)->GetStringUTFChars(env, js, NULL);
        envp[i] = strdup(cs);
        (*env)->ReleaseStringUTFChars(env, js, cs);
        (*env)->DeleteLocalRef(env, js);
    }

    int child_pid = -1;
    int master_fd = senvia_pty_spawn_raw(exec_path, argv, envp, cwd_path, rows, cols, &child_pid);

    for (jsize i = 0; i <= argc; ++i) free(argv[i]);
    free(argv);
    for (jsize i = 0; i < envc; ++i) free(envp[i]);
    free(envp);
    if (cwd_path) (*env)->ReleaseStringUTFChars(env, jCwd, cwd_path);
    (*env)->ReleaseStringUTFChars(env, jExec, exec_path);

    if (master_fd < 0) return -1LL;
    return (((jlong)master_fd) << 32) | ((jlong)(uint32_t)child_pid);
}

JNIEXPORT jint JNICALL
Java_com_senvia_workspace_terminal_PtyBridge_nativeRead(
        JNIEnv* env, jclass clazz, jint fd, jbyteArray buf, jint offset, jint len) {
    (void)clazz;
    if (len <= 0) return 0;
    jbyte tmp[4096];
    jint cap = len > (jint)sizeof(tmp) ? (jint)sizeof(tmp) : len;
    ssize_t n = read(fd, tmp, (size_t)cap);
    if (n > 0) (*env)->SetByteArrayRegion(env, buf, offset, (jsize)n, tmp);
    return (jint)n;
}

JNIEXPORT jint JNICALL
Java_com_senvia_workspace_terminal_PtyBridge_nativeWrite(
        JNIEnv* env, jclass clazz, jint fd, jbyteArray buf, jint offset, jint len) {
    (void)clazz;
    if (len <= 0) return 0;
    jbyte tmp[4096];
    jint cap = len > (jint)sizeof(tmp) ? (jint)sizeof(tmp) : len;
    (*env)->GetByteArrayRegion(env, buf, offset, cap, tmp);
    return (jint)write(fd, tmp, (size_t)cap);
}

JNIEXPORT void JNICALL
Java_com_senvia_workspace_terminal_PtyBridge_nativeResize(
        JNIEnv* env, jclass clazz, jint fd, jint rows, jint cols, jint pw, jint ph) {
    (void)env; (void)clazz;
    (void)senvia_pty_resize_raw(fd, rows, cols, pw, ph);
}

JNIEXPORT void JNICALL
Java_com_senvia_workspace_terminal_PtyBridge_nativeSignal(
        JNIEnv* env, jclass clazz, jint pid, jint sig) {
    (void)env; (void)clazz;
    if (pid > 1) (void)kill((pid_t)pid, sig);
}

JNIEXPORT jint JNICALL
Java_com_senvia_workspace_terminal_PtyBridge_nativeWaitFor(
        JNIEnv* env, jclass clazz, jint pid) {
    (void)env; (void)clazz;
    int status = 0;
    if (waitpid((pid_t)pid, &status, 0) < 0) return -1;
    return WIFEXITED(status) ? WEXITSTATUS(status) : (128 + WTERMSIG(status));
}

JNIEXPORT void JNICALL
Java_com_senvia_workspace_terminal_PtyBridge_nativeClose(
        JNIEnv* env, jclass clazz, jint fd) {
    (void)env; (void)clazz;
    if (fd >= 0) close(fd);
}
#endif
