package io.tebex.minecraft.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.google.gson.Gson;
import io.tebex.minecraft.util.CommandResult;
import io.tebex.minecraft.util.PlayerIdentity;
import io.tebex.model.DuePlayersResponse;
import io.tebex.model.OfflineCommandsResponse;
import io.tebex.model.QueuedCommand;
import io.tebex.model.QueuedPlayer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Deliveries survive lost tasks, broken commands, restarts and badly timed joins. */
class DeliveryRecoveryTest {
  private static final Gson GSON = new Gson();
  private static final String STEVE = "123456781234123412341234567890ab";

  private Host host;

  @BeforeEach
  void connect() {
    host = new Host();
    host.connect("good", false).join();
    host.tickSafely();
  }

  @AfterEach
  void stop() {
    host.shutdown();
  }

  @Test
  void lostPlayerTaskDuringCheckExpiresAndCheckingResumes() {
    host.dropPlayerTasks = true;
    CompletableFuture<String[]> check = host.checkCommandQueue();
    host.dropPlayerTasks = false;
    host.api.commands = Arrays.asList(command(1));
    assertFalse(check.isDone());

    tickAt(TebexRuntime.HOST_TIMEOUT_MILLIS);
    assertTrue(check.isDone());
    tickAt(200_000);
    tickAt(200_050);
    assertEquals(1, host.executed.size());
  }

  @Test
  void commandThatNeverStartedIsRetriedAndItsLateTaskDoesNothing() {
    queue(command(1));
    host.deferDispatch = true;
    host.tickSafely();
    host.deferDispatch = false;
    tickAt(TebexRuntime.HOST_TIMEOUT_MILLIS);
    assertTrue(host.api.deleted.isEmpty());

    host.deferred.forEach(Runnable::run);
    assertTrue(host.executed.isEmpty());

    queue(command(1));
    host.tickSafely();
    assertEquals(1, host.executed.size());
  }

  @Test
  void commandThatStartedButNeverFinishedIsNotRunAgain() {
    host.neverFinish = true;
    queue(command(1), command(2));
    host.tickSafely();
    assertEquals(1, host.executed.size());

    host.neverFinish = false;
    tickAt(TebexRuntime.HOST_TIMEOUT_MILLIS);
    queue(command(1));
    host.tickSafely();
    tickAt(TebexRuntime.HOST_TIMEOUT_MILLIS + 6_000);
    assertEquals(2, host.executed.size());
    assertEquals(Arrays.asList(1, 2), host.api.deleted);
  }

  @Test
  void errorThrownByOneCommandIsReportedWithoutBlockingTheNext() {
    host.throwOnce = true;
    queue(command(1), command(2));
    host.tickSafely();
    assertEquals(1, host.executed.size());
    assertTrue(host.logs.toString().contains("NoClassDefFoundError"));
  }

  @Test
  void shutdownConfirmsExecutedCommands() {
    queue(command(1));
    host.clock.now = 100;
    host.tickSafely();
    assertEquals(1, host.executed.size());
    assertTrue(host.api.deleted.isEmpty());
    host.shutdown();
    assertEquals(Arrays.asList(1), host.api.deleted);
  }

  @Test
  void changingStoreConfirmsCommandsExecutedForTheOldOne() {
    queue(command(1));
    host.clock.now = 100;
    host.tickSafely();
    host.connect("other", false).join();
    assertEquals(Arrays.asList(1), host.api.deleted);
    org.mockito.Mockito.verify(host.api.client).deleteCommands("good", Arrays.asList(1));
  }

  @Test
  void joinDuringARunningCheckTriggersAnotherCheck() {
    host.api.commands = Arrays.asList(command(1));
    host.api.pendingDue = CompletableFuture.completedFuture(due(true));
    CompletableFuture<OfflineCommandsResponse> slow = new CompletableFuture<>();
    when(host.api.client.getOfflineCommands(anyString())).thenReturn(slow);
    host.online = false;
    host.checkCommandQueue();
    host.online = true;
    host.getRuntime().onPlayerJoin("Steve", PlayerIdentity.uuid(STEVE), "127.0.0.1");
    slow.complete(GSON.fromJson("{\"commands\":[]}", OfflineCommandsResponse.class));

    host.tickSafely();
    host.tickSafely();
    assertEquals(1, host.executed.size());
  }

  @Test
  void joinDuringAFailingCheckRespectsTheBackoff() {
    host.online = false;
    host.checkCommandQueue().join();
    host.api.pendingDue = new CompletableFuture<>();
    host.checkCommandQueue();
    host.getRuntime().onPlayerJoin("Steve", PlayerIdentity.uuid(STEVE), "127.0.0.1");
    host.api.pendingDue.completeExceptionally(new IllegalStateException("HTTP 429"));
    org.mockito.Mockito.clearInvocations(host.api.client);
    tickAt(299_000);
    org.mockito.Mockito.verify(host.api.client, org.mockito.Mockito.never())
        .getDuePlayers(anyString());
  }

  @Test
  void backlogDrainsInOrderWithinOneTick() {
    QueuedCommand[] backlog = new QueuedCommand[2_000];
    List<String> expected = new ArrayList<>();
    for (int id = 1; id <= backlog.length; id++) {
      backlog[id - 1] = command(id);
      expected.add("give Steve " + id);
    }
    queue(backlog);
    host.tickSafely();
    assertEquals(expected, host.executed);
  }

  @Test
  void slowCommandsYieldToTheServerBetweenTicks() {
    host.commandCostMillis = 15;
    queue(command(1), command(2), command(3), command(4));
    host.tickSafely();
    assertEquals(2, host.executed.size());
    host.tickSafely();
    assertEquals(4, host.executed.size());
  }

  @Test
  void failureLogIdentifiesCommandPlayerAndPayment() {
    host.fail = true;
    queue(command(1));
    host.tickSafely();
    String logs = host.logs.toString();
    assertTrue(logs.contains("Dispatching command 'give Steve 1' for player 'Steve'"), logs);
    assertTrue(logs.contains("Manually try `give Steve 1` for player 'Steve'"), logs);
    assertTrue(logs.contains("https://creator.tebex.io/payments/77"), logs);
  }

  @Test
  void bedrockIdentifiersAreReadFromEitherFieldInEitherBase() {
    for (String json :
        new String[] {
          "{\"uuid\":\"2533274913322943\"}",
          "{\"xuid\":\"2533274913322943\"}",
          "{\"uuid\":\"000900000753b7bf\"}",
          "{\"xuid\":\"000900000753B7BF\"}"
        }) {
      QueuedPlayer player = GSON.fromJson(json, QueuedPlayer.class);
      long expected = json.contains("2533") ? 2533274913322943L : 0x000900000753B7BFL;
      assertFalse(PlayerIdentity.hasUuid(player), json);
      assertEquals(Long.valueOf(expected), PlayerIdentity.xuid(player), json);
    }
    QueuedPlayer java = GSON.fromJson("{\"uuid\":\"" + STEVE + "\"}", QueuedPlayer.class);
    assertTrue(PlayerIdentity.hasUuid(java));
    assertFalse(PlayerIdentity.hasXuid(java));
  }

  private void queue(QueuedCommand... commands) {
    host.api.commands = Arrays.asList(commands);
    host.checkCommandQueue().join();
    host.api.commands = Collections.emptyList();
  }

  private void tickAt(long now) {
    host.clock.now = now;
    host.tickSafely();
  }

  private static DuePlayersResponse due(boolean offline) {
    return GSON.fromJson(
        "{\"meta\":{\"next_check\":120,\"execute_offline\":"
            + offline
            + "},\"players\":[{\"id\":1,\"name\":\"Steve\",\"uuid\":\""
            + STEVE
            + "\"}]}",
        DuePlayersResponse.class);
  }

  private static QueuedCommand command(int id) {
    QueuedCommand command =
        GSON.fromJson(
            "{\"id\":" + id + ",\"payment\":77,\"command\":\"give {name} " + id + "\"}",
            QueuedCommand.class);
    command.bindOnlinePlayer(due(false).getPlayers().get(0));
    return command;
  }

  private static final class Host extends MockPluginPlatform {
    final RuntimeTest.Api api;
    final RuntimeTest.TestClock clock;
    final List<String> executed = new ArrayList<>();
    final List<String> logs = new ArrayList<>();
    final List<Runnable> deferred = new ArrayList<>();
    boolean online = true;
    boolean dropPlayerTasks;
    boolean deferDispatch;
    boolean neverFinish;
    boolean throwOnce;
    boolean fail;
    long commandCostMillis;

    Host() {
      this(new RuntimeTest.Api(), new RuntimeTest.TestClock());
    }

    private Host(RuntimeTest.Api api, RuntimeTest.TestClock clock) {
      super(key -> new SdkSession(key, api.client), clock);
      this.api = api;
      this.clock = clock;
    }

    @Override
    public boolean isPlayerOnline(Object player) {
      return online;
    }

    @Override
    public CompletableFuture<CommandResult> dispatchCommandAsync(
        String command, Supplier<Boolean> active) {
      if (!neverFinish) return null;
      if (active.get()) executed.add(command);
      return new CompletableFuture<>();
    }

    @Override
    public CommandResult dispatchCommand(String command) {
      if (throwOnce) {
        throwOnce = false;
        throw new NoClassDefFoundError("other/plugin/Missing");
      }
      clock.now += commandCostMillis;
      executed.add(command);
      return CommandResult.from(!fail);
    }

    @Override
    public void executeBlocking(Runnable action) {
      if (deferDispatch) deferred.add(action);
      else action.run();
    }

    @Override
    public void executeForPlayer(Object player, Runnable action, Runnable retired) {
      if (!dropPlayerTasks) action.run();
    }

    @Override
    public void log(java.util.logging.Level level, String message) {
      logs.add(message);
    }
  }
}
