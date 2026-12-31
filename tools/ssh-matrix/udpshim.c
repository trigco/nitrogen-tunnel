// VM network-policy shim for the SSH matrix (test-only,
// never shipped). This sandbox intercepts Java TCP
// connections to 127.0.0.1 (answers "muse: Other TCP
// connections is turned off...") and returns EPERM for
// unconnected UDP sendto(), while ::1 TCP and connected
// UDP send() work. The shim rewrites, for libc callers
// (the JVM):
//   bind/connect to 127.0.0.0/8 (incl. JDK's v4-mapped
//     ::ffff:127.x form) -> [::1] same port
//   sendto/sendmsg with an address -> connect + send
// Go test servers bypass libc (raw syscalls), so they
// listen on [::1] explicitly and rewrite 127.0.0.1 dial
// targets to [::1] themselves.
#define _GNU_SOURCE
#include <sys/socket.h>
#include <netinet/in.h>
#include <dlfcn.h>
#include <stddef.h>
#include <string.h>

typedef int (*conn_fn)(int, const struct sockaddr *, socklen_t);
typedef ssize_t (*sendto_fn)(int, const void *, size_t, int,
                             const struct sockaddr *, socklen_t);
typedef ssize_t (*sendmsg_fn)(int, const struct msghdr *, int);

// If addr is IPv4 loopback (plain or v4-mapped), fill out
// with [::1]:same-port and return 1.
static int loopback6(const struct sockaddr *a, socklen_t al,
                     struct sockaddr_in6 *out) {
    if (!a) return 0;
    memset(out, 0, sizeof(*out));
    out->sin6_family = AF_INET6;
    out->sin6_addr = in6addr_loopback;
    if (a->sa_family == AF_INET &&
        al >= (socklen_t)sizeof(struct sockaddr_in)) {
        const struct sockaddr_in *in =
            (const struct sockaddr_in *)a;
        if ((ntohl(in->sin_addr.s_addr) >> 24) != 127)
            return 0;
        out->sin6_port = in->sin_port;
        return 1;
    }
    if (a->sa_family == AF_INET6 &&
        al >= (socklen_t)sizeof(struct sockaddr_in6)) {
        const struct sockaddr_in6 *in =
            (const struct sockaddr_in6 *)a;
        const unsigned char *b = in->sin6_addr.s6_addr;
        // ::ffff:127.x.x.x (JDK's default form)
        if (b[0] || b[1] || b[2] || b[3] || b[4] || b[5] ||
            b[6] || b[7] || b[8] || b[9] || b[10] != 0xff ||
            b[11] != 0xff || b[12] != 127)
            return 0;
        out->sin6_port = in->sin6_port;
        return 1;
    }
    return 0;
}

// Only convert on AF_INET6 sockets (the JDK's); a plain
// AF_INET socket (python helpers) keeps real 127.0.0.1.
static int fdIsV6(int fd) {
    int domain = 0;
    socklen_t len = sizeof(domain);
    return getsockopt(fd, SOL_SOCKET, SO_DOMAIN, &domain,
                      &len) == 0 &&
           domain == AF_INET6;
}

int connect(int fd, const struct sockaddr *a, socklen_t al) {
    static conn_fn real;
    if (!real) real = (conn_fn)dlsym(RTLD_NEXT, "connect");
    struct sockaddr_in6 v6;
    if (fdIsV6(fd) && loopback6(a, al, &v6))
        return real(fd, (struct sockaddr *)&v6, sizeof(v6));
    return real(fd, a, al);
}

int bind(int fd, const struct sockaddr *a, socklen_t al) {
    static conn_fn real;
    if (!real) real = (conn_fn)dlsym(RTLD_NEXT, "bind");
    struct sockaddr_in6 v6;
    if (fdIsV6(fd) && loopback6(a, al, &v6))
        return real(fd, (struct sockaddr *)&v6, sizeof(v6));
    return real(fd, a, al);
}

ssize_t sendto(int fd, const void *b, size_t n, int f,
               const struct sockaddr *a, socklen_t al) {
    static sendto_fn real;
    static conn_fn conn;
    if (!real) {
        real = (sendto_fn)dlsym(RTLD_NEXT, "sendto");
        conn = (conn_fn)dlsym(RTLD_NEXT, "connect");
    }
    struct sockaddr_in6 v6;
    if (a && al && fdIsV6(fd) && loopback6(a, al, &v6)) {
        a = (const struct sockaddr *)&v6;
        al = sizeof(v6);
    }
    if (a && al && conn(fd, a, al) == 0)
        return real(fd, b, n, f, NULL, 0);
    return real(fd, b, n, f, a, al);
}

ssize_t sendmsg(int fd, const struct msghdr *m, int f) {
    static sendmsg_fn real;
    static conn_fn conn;
    if (!real) {
        real = (sendmsg_fn)dlsym(RTLD_NEXT, "sendmsg");
        conn = (conn_fn)dlsym(RTLD_NEXT, "connect");
    }
    struct sockaddr_in6 v6;
    const struct sockaddr *dest =
        m ? (const struct sockaddr *)m->msg_name : NULL;
    socklen_t destLen = m ? m->msg_namelen : 0;
    if (dest && fdIsV6(fd) && loopback6(dest, destLen, &v6)) {
        dest = (const struct sockaddr *)&v6;
        destLen = sizeof(v6);
    }
    if (m && dest && destLen &&
        conn(fd, dest, destLen) == 0) {
        struct msghdr copy = *m;
        copy.msg_name = NULL;
        copy.msg_namelen = 0;
        return real(fd, &copy, f);
    }
    return real(fd, m, f);
}
