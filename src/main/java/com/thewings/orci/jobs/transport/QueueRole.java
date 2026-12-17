package com.thewings.orci.jobs.transport;

/** Logical queues defined by AI integration specification section 6.1. */
public enum QueueRole {
  /** Backend-to-restoration-worker request queue ({@code orci-restoration-requests}). */
  RESTORATION,
  /** Direct backend-to-recognition-worker request queue ({@code orci-recognition-requests}). */
  RECOGNITION,
  /** Worker-to-backend lifecycle event queue ({@code orci-job-events}). */
  EVENTS
}
