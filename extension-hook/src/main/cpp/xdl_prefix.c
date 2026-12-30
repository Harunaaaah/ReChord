// Built together with xdl.c, whose symbol table helpers are private to that
// file. Some of ART's functions carry a compiler-made suffix that differs from
// device to device, so they can only be found by how their name starts.
#include "xdl_prefix.h"
#include "xdl.c"

void *xdl_dsym_prefix(void *handle, const char *prefix, size_t *symbol_size) {
    if (handle == NULL || prefix == NULL) return NULL;
    if (symbol_size != NULL) *symbol_size = 0;

    xdl_t *self = (xdl_t *) handle;
    xdl_ensure_symtab_loaded(self);
    if (self->symtab == NULL) return NULL;

    size_t length = strlen(prefix);
    for (size_t i = 0; i < self->symtab_cnt; i++) {
        ElfW(Sym) *sym = self->symtab + i;
        if (!XDL_SYMTAB_IS_EXPORT_SYM(sym->st_shndx) || sym->st_name >= self->strtab_sz) continue;
        if (strncmp(self->strtab + sym->st_name, prefix, length) != 0) continue;
        return xdl_resolve_symbol_address(self, sym, symbol_size);
    }
    return NULL;
}
