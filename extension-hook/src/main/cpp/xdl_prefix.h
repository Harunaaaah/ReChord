#pragma once
#include <stddef.h>
#include "xdl.h"

#ifdef __cplusplus
extern "C" {
#endif

/** Like xdl_dsym, but takes the first symbol whose name starts with `prefix`. */
void *xdl_dsym_prefix(void *handle, const char *prefix, size_t *symbol_size);

#ifdef __cplusplus
}
#endif
