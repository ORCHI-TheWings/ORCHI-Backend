package com.thewings.orchi.practice;

/** Server-side state of a {@code PracticeSession}. Pausing is client-only and not modelled. */
public enum SessionStatus {
  IN_PROGRESS,
  ENDED,
  ABORTED
}
