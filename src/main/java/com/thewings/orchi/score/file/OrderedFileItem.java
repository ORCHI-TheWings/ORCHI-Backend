package com.thewings.orchi.score.file;

/** Common view of request items carrying a {@code fileOrder} value. */
interface OrderedFileItem {

  /** Returns the zero-based page order of the file item. */
  Integer fileOrder();
}
