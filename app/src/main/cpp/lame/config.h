#ifndef CONFIG_H
#define CONFIG_H

#define HAVE_ERRNO_H 1
#define HAVE_FCNTL_H 1
#define HAVE_INTTYPES_H 1
#define HAVE_LIMITS_H 1
#define HAVE_MEMORY_H 1
#define HAVE_STDINT_H 1
#define HAVE_STDLIB_H 1
#define HAVE_STRING_H 1
#define HAVE_STRINGS_H 1
#define HAVE_SYS_STAT_H 1
#define HAVE_SYS_TYPES_H 1
#define HAVE_UNISTD_H 1
#define STDC_HEADERS 1

#define HAVE_DLFCN_H 1
#define HAVE_GETTIMEOFDAY 1
#define HAVE_MKDIR 1
#define HAVE_STRCHR 1
#define HAVE_STRRCHR 1
#define HAVE_STRSTR 1
#define HAVE_STRTOL 1
#define HAVE_LONG_LONG 1

#define WITH_FLOAT_IEEE 1
#define HAVE_IEEEFP_H 0

/* 原 config.h.in 由 configure 检测后注入；Android(ARM/x86) 上 float 均为 IEEE754 单精度 */
typedef float ieee754_float32_t;
typedef double ieee754_float64_t;

#ifndef _GNU_SOURCE
#define _GNU_SOURCE 1
#endif

#endif
