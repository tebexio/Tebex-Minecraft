package io.tebex.minecraft.runtime;

import io.tebex.model.QueuedCommand;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.LongSupplier;

/** Session-local delivery ledger. Only completed dispatch attempts become acknowledgements. */
final class DeliveryQueue {
  /** Longest run of back-to-back commands, so a backlog cannot consume a whole server tick. */
  private static final long BUDGET_MILLIS = 20L;

  private final LongSupplier clock;
  private final Function<QueuedCommand, CompletableFuture<Boolean>> dispatch;
  private final Map<Integer, Entry> pending = new LinkedHashMap<>();
  private final Set<Integer> dispatched = new HashSet<>();
  private final Set<Integer> acknowledgements = new LinkedHashSet<>();
  private boolean running;
  private boolean closed;
  private long sequence;

  DeliveryQueue(LongSupplier clock, Function<QueuedCommand, CompletableFuture<Boolean>> dispatch) {
    this.clock = clock;
    this.dispatch = dispatch;
  }

  synchronized void offer(QueuedCommand command) {
    if (closed || pending.containsKey(command.getId()) || dispatched.contains(command.getId()))
      return;
    pending.put(
        command.getId(),
        new Entry(
            command, clock.getAsLong() + Math.max(0L, command.getDelay()) * 1000L, sequence++));
  }

  /** Runs due commands one at a time, in order, until none are left or the time budget is spent. */
  void pump() {
    long stopAt = clock.getAsLong() + BUDGET_MILLIS;
    do {
      Entry next = takeNext();
      if (next == null) return;
      CompletableFuture<Boolean> result = start(next);
      if (!result.isDone()) {
        // Continue on the completing thread, normally the server's, instead of the next tick.
        result.whenComplete(
            (attempted, error) -> {
              finish(next, error == null && Boolean.TRUE.equals(attempted));
              pump();
            });
        return;
      }
      finish(next, !result.isCompletedExceptionally() && Boolean.TRUE.equals(result.getNow(false)));
    } while (clock.getAsLong() < stopAt);
  }

  private synchronized Entry takeNext() {
    if (closed || running) return null;
    long now = clock.getAsLong();
    Entry next =
        pending.values().stream()
            .filter(e -> e.due <= now)
            .min(Comparator.comparingLong((Entry e) -> e.due).thenComparingLong(e -> e.sequence))
            .orElse(null);
    running = next != null;
    return next;
  }

  private CompletableFuture<Boolean> start(Entry entry) {
    try {
      return dispatch.apply(entry.command);
    } catch (Exception failure) {
      return CompletableFuture.completedFuture(false);
    }
  }

  private synchronized void finish(Entry entry, boolean attempted) {
    pending.remove(entry.command.getId());
    if (!closed && attempted) {
      dispatched.add(entry.command.getId());
      acknowledgements.add(entry.command.getId());
    }
    running = false;
  }

  synchronized List<Integer> acknowledgements() {
    return new ArrayList<>(acknowledgements);
  }

  synchronized void acknowledged(List<Integer> ids) {
    acknowledgements.removeAll(ids);
  }

  synchronized void close() {
    closed = true;
    pending.clear();
    acknowledgements.clear();
    dispatched.clear();
  }

  private static final class Entry {
    final QueuedCommand command;
    final long due;
    final long sequence;

    Entry(QueuedCommand command, long due, long sequence) {
      this.command = command;
      this.due = due;
      this.sequence = sequence;
    }
  }
}
