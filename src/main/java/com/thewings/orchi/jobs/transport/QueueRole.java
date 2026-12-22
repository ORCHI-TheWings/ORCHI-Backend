package com.thewings.orchi.jobs.transport;

/** Logical queues defined by AI integration specification section 6.1. */
public enum QueueRole {
  /** Backend-to-restoration-worker request queue ({@code orchi-restoration-requests}). */
  RESTORATION,
  /** Direct backend-to-recognition-worker request queue ({@code orchi-recognition-requests}). */
  RECOGNITION,
  /** Worker-to-backend lifecycle event queue ({@code orchi-job-events}). */
  EVENTS
}
