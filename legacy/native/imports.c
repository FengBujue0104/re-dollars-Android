// Link-time declarations for the three Android libc imports. Not a runtime library.
typedef __SIZE_TYPE__ size_t;
void *malloc(size_t n) { return 0; }
void *calloc(size_t n,size_t s) { return 0; }
void free(void *p) {}
