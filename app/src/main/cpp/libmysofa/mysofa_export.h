/* Hand-written replacement for libmysofa's generated mysofa_export.h.
   The vendored copy is always built as a static library, so nothing is exported. */
#ifndef MYSOFA_EXPORT_H
#define MYSOFA_EXPORT_H

#define MYSOFA_EXPORT
#define MYSOFA_NO_EXPORT
#define MYSOFA_DEPRECATED
#define MYSOFA_DEPRECATED_EXPORT MYSOFA_EXPORT
#define MYSOFA_DEPRECATED_NO_EXPORT MYSOFA_NO_EXPORT

#endif /* MYSOFA_EXPORT_H */
