package com.thewings.orchi.jobs.transport;

/** Recognition execution route controlling {@code payload.mode} and the target request queue. */
public enum AiRoute {
  /** Direct route: sends {@code JobRequest} straight to the recognition queue. */
  DIRECT(QueueRole.RECOGNITION),
  /** Restoration route: sends {@code JobRequest} to the restoration queue first. */
  RESTORE(QueueRole.RESTORATION);

  private final QueueRole targetQueue;

  AiRoute(QueueRole targetQueue) {
    this.targetQueue = targetQueue;
  }

  /** Returns the request queue role that accepts jobs for this route. */
  public QueueRole targetQueue() {
    return targetQueue;
  }
}
