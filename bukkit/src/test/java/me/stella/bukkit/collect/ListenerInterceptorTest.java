package me.stella.bukkit.collect;

import me.stella.bukkit.collect.CollectTestSupport.BaseEvent;
import me.stella.bukkit.collect.CollectTestSupport.Rig;
import me.stella.bukkit.collect.CollectTestSupport.SubEvent;
import me.stella.bukkit.collect.ListenerInterceptor.Strategy;
import org.bukkit.event.EventException;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.plugin.TimedRegisteredListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static me.stella.bukkit.collect.CollectTestSupport.fire;
import static me.stella.bukkit.collect.CollectTestSupport.plugin;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ListenerInterceptorTest {

    public static class Handlers implements Listener {
        final List<String> log;
        final String name;
        RuntimeException toThrow;
        boolean cancel;

        Handlers(String name, List<String> log) {
            this.name = name;
            this.log = log;
        }

        public void onBase(BaseEvent e) {
            log.add(name);
            if (cancel) {
                e.setCancelled(true);
            }
            if (toThrow != null) {
                throw toThrow;
            }
        }

        public void onSub(SubEvent e) {
            log.add(name);
        }

        public void onNothing(BaseEvent e) {
        }
    }

    private static final Plugin P1 = plugin("P1");
    private static final Plugin P2 = plugin("P2");

    private static EventExecutor hidden(String method, Class<? extends org.bukkit.event.Event> event) throws Exception {
        Method m = Handlers.class.getMethod(method, event);
        return EventExecutor.create(m, event);
    }

    private static RegisteredListener reg(HandlerList list, Plugin plugin, Handlers h, String method,
                                          Class<? extends org.bukkit.event.Event> event, EventPriority prio,
                                          boolean ignoreCancelled) throws Exception {
        RegisteredListener rl = new RegisteredListener(h, hidden(method, event), prio, plugin, ignoreCancelled);
        list.register(rl);
        return rl;
    }

    private static List<String> runOrder(Rig rig, boolean wrap, boolean swap) throws Exception {
        HandlerList list = new HandlerList();
        List<String> log = new ArrayList<>();
        EventPriority[] scrambled = {EventPriority.HIGH, EventPriority.LOWEST, EventPriority.MONITOR,
                EventPriority.NORMAL, EventPriority.LOW, EventPriority.HIGHEST, EventPriority.NORMAL};
        int i = 0;
        for (EventPriority p : scrambled) {
            reg(list, P1, new Handlers(p.name() + (i++), log), "onBase", BaseEvent.class, p, false);
        }
        if (wrap) {
            ListenerInterceptor.PassResult r = rig.interceptor(swap).wrap(list);
            assertEquals(scrambled.length, r.wrapped());
        }
        fire(new BaseEvent(list));
        return log;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void orderAcrossPrioritiesIsUnchanged(boolean swap) throws Exception {
        Rig rig = new Rig();
        List<String> plain = runOrder(rig, false, swap);
        List<String> wrapped = runOrder(rig, true, swap);
        assertEquals(List.of("LOWEST1", "LOW4", "NORMAL3", "NORMAL6", "HIGH0", "HIGHEST5", "MONITOR2"), plain);
        assertEquals(plain, wrapped);
        assertEquals(7L, rig.counts().values().stream().mapToLong(Long::longValue).sum());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void registrationOrderWithinOnePriorityIsKeptWhenOnlySomeAreWrapped(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        List<String> log = new ArrayList<>();
        Handlers skipped = new Handlers("b", log);
        for (String n : new String[] {"a", "b", "c", "d"}) {
            reg(list, P1, n.equals("b") ? skipped : new Handlers(n, log), "onBase", BaseEvent.class,
                    EventPriority.NORMAL, false);
        }
        ListenerInterceptor ic = new ListenerInterceptor(rig.engine, rig.gate, swap, rl -> rl.getListener() == skipped);
        assertEquals(3, ic.wrap(list).wrapped());
        fire(new BaseEvent(list));
        assertEquals(List.of("a", "b", "c", "d"), log);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void ignoreCancelledIsHonouredAndSkippedCallsAreNotTimed(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        List<String> log = new ArrayList<>();
        Handlers canceller = new Handlers("canceller", log);
        canceller.cancel = true;
        reg(list, P1, canceller, "onBase", BaseEvent.class, EventPriority.LOW, false);
        reg(list, P1, new Handlers("ignoring", log), "onNothing", BaseEvent.class, EventPriority.NORMAL, true);
        reg(list, P1, new Handlers("seeing", log), "onBase", BaseEvent.class, EventPriority.HIGH, false);
        rig.interceptor(swap).wrap(list);
        fire(new BaseEvent(list));
        assertEquals(List.of("canceller", "seeing"), log);
        Map<String, Long> c = rig.counts();
        assertEquals(2L, c.get(Handlers.class.getName() + "#onBase"));
        assertFalse(c.containsKey(Handlers.class.getName() + "#onNothing"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sameExceptionInstancePropagatesAndIsStillTimed(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        Handlers h = new Handlers("thrower", new ArrayList<>());
        h.toThrow = new IllegalStateException("boom");
        reg(list, P1, h, "onBase", BaseEvent.class, EventPriority.NORMAL, false);
        rig.interceptor(swap).wrap(list);
        Throwable t = assertThrows(Throwable.class, () -> fire(new BaseEvent(list)));
        assertSame(h.toThrow, t);
        assertEquals(1L, rig.counts().get(Handlers.class.getName() + "#onBase"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void checkedExceptionFromDelegateIsTheSameInstance(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        EventException ex = new EventException("checked");
        EventExecutor thrower = (l, e) -> {
            throw ex;
        };
        list.register(new RegisteredListener(new Handlers("x", new ArrayList<>()), thrower, EventPriority.NORMAL, P1, false));
        rig.interceptor(swap).wrap(list);
        assertSame(ex, assertThrows(EventException.class, () -> fire(new BaseEvent(list))));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void nonMatchingSubtypeIsPassedUntimed(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        List<String> log = new ArrayList<>();
        reg(list, P1, new Handlers("sub", log), "onSub", SubEvent.class, EventPriority.NORMAL, false);
        reg(list, P1, new Handlers("base", log), "onBase", BaseEvent.class, EventPriority.NORMAL, false);
        rig.interceptor(swap).wrap(list);
        fire(new BaseEvent(list));
        assertEquals(List.of("base"), log);
        Map<String, Long> c = rig.counts();
        assertFalse(c.containsKey(Handlers.class.getName() + "#onSub"));
        assertEquals(1L, c.get(Handlers.class.getName() + "#onBase"));
        fire(new SubEvent(list));
        assertEquals(1L, rig.counts().get(Handlers.class.getName() + "#onSub"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void unregisterByListenerPluginAndUnregisterAllStillWork(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        List<String> log = new ArrayList<>();
        Handlers a = new Handlers("a", log);
        Handlers b = new Handlers("b", log);
        Handlers c = new Handlers("c", log);
        reg(list, P1, a, "onBase", BaseEvent.class, EventPriority.LOW, false);
        reg(list, P2, b, "onBase", BaseEvent.class, EventPriority.NORMAL, false);
        reg(list, P2, c, "onBase", BaseEvent.class, EventPriority.HIGH, false);
        rig.interceptor(swap).wrap(list);

        list.unregister((Listener) a);
        fire(new BaseEvent(list));
        assertEquals(List.of("b", "c"), log);

        log.clear();
        list.unregister(P2);
        fire(new BaseEvent(list));
        assertEquals(List.of(), log);

        reg(list, P1, a, "onBase", BaseEvent.class, EventPriority.LOW, false);
        rig.interceptor(swap).wrap(list);
        HandlerList.unregisterAll(P1);
        fire(new BaseEvent(list));
        assertEquals(List.of(), log);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void unregisterByOriginalObjectMatchesOnlyForExecutorSwap(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        List<String> log = new ArrayList<>();
        RegisteredListener original = reg(list, P1, new Handlers("a", log), "onBase", BaseEvent.class,
                EventPriority.NORMAL, false);
        rig.interceptor(swap).wrap(list);
        list.unregister(original);
        fire(new BaseEvent(list));
        // documented exception: with list replacement the original object no longer matches
        assertEquals(swap ? List.of() : List.of("a"), log);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void doubleWrapIsANoOp(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        List<String> log = new ArrayList<>();
        reg(list, P1, new Handlers("a", log), "onBase", BaseEvent.class, EventPriority.NORMAL, false);
        ListenerInterceptor ic = rig.interceptor(swap);
        assertEquals(1, ic.wrap(list).wrapped());
        RegisteredListener[] before = list.getRegisteredListeners().clone();
        EventExecutor[] execs = new EventExecutor[]{before[0].getExecutor()};
        ListenerInterceptor.PassResult second = ic.wrap(list);
        assertEquals(0, second.wrapped());
        assertEquals(1, second.alreadyWrapped());
        assertEquals(1, ic.trackedCount());
        assertSame(before[0], list.getRegisteredListeners()[0]);
        assertSame(execs[0], before[0].getExecutor());
        // a second interceptor must not double wrap either
        assertEquals(0, rig.interceptor(swap).wrap(list).wrapped());
        fire(new BaseEvent(list));
        assertEquals(1L, rig.counts().get(Handlers.class.getName() + "#onBase"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void restorePutsBackExactlyWhatWasThere(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        List<String> log = new ArrayList<>();
        RegisteredListener a = reg(list, P1, new Handlers("a", log), "onBase", BaseEvent.class, EventPriority.LOW, false);
        RegisteredListener b = reg(list, P1, new Handlers("b", log), "onBase", BaseEvent.class, EventPriority.HIGH, false);
        EventExecutor ea = a.getExecutor();
        EventExecutor eb = b.getExecutor();
        ListenerInterceptor ic = rig.interceptor(swap);
        ic.wrap(list);
        assertEquals(swap ? Strategy.EXECUTOR_SWAP : Strategy.LIST_REPLACEMENT, ic.strategy());
        assertInstanceOf(OphanimTimedExecutor.class, list.getRegisteredListeners()[0].getExecutor());

        ListenerInterceptor.RestoreResult r = ic.restore();
        assertEquals(2, r.restored());
        assertEquals(0, r.notRestorable());
        RegisteredListener[] now = list.getRegisteredListeners();
        assertSame(a, now[0]);
        assertSame(b, now[1]);
        assertSame(ea, a.getExecutor());
        assertSame(eb, b.getExecutor());
        assertEquals(0, ic.trackedCount());
        fire(new BaseEvent(list));
        assertEquals(List.of("a", "b"), log);
        assertTrue(rig.counts().isEmpty() || rig.counts().values().stream().allMatch(v -> v == 0L));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void restoreLeavesAThirdPartysValueAloneAndCountsIt(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        List<String> log = new ArrayList<>();
        RegisteredListener a = reg(list, P1, new Handlers("a", log), "onBase", BaseEvent.class, EventPriority.LOW, false);
        reg(list, P1, new Handlers("b", log), "onBase", BaseEvent.class, EventPriority.HIGH, false);
        ListenerInterceptor ic = rig.interceptor(swap);
        ic.wrap(list);
        Object thirdParty;
        if (swap) {
            EventExecutor ours = a.getExecutor();
            EventExecutor theirs = (l, e) -> ours.execute(l, e);
            var f = RegisteredListener.class.getDeclaredField("executor");
            f.setAccessible(true);
            f.set(a, theirs);
            thirdParty = theirs;
        } else {
            RegisteredListener ours = list.getRegisteredListeners()[0];
            RegisteredListener theirs = new RegisteredListener(ours.getListener(), ours.getExecutor(), ours.getPriority(),
                    ours.getPlugin(), false);
            list.unregister(ours);
            list.register(theirs);
            thirdParty = theirs;
        }
        ListenerInterceptor.RestoreResult r = ic.restore();
        assertEquals(1, r.notRestorable());
        assertEquals(1, r.restored());
        assertEquals(1, ic.coverage().notRestorable());
        if (swap) {
            assertSame(thirdParty, a.getExecutor());
        } else {
            assertSame(thirdParty, list.getRegisteredListeners()[0]);
        }
        // the plugin still works, and our leftover wrapper stays harmless once the gate is off
        rig.gate.setRecording(false);
        fire(new BaseEvent(list));
        assertEquals(List.of("a", "b"), log);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void restoreOfAnUnregisteredListenerIsCountedAsGone(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        reg(list, P1, new Handlers("a", new ArrayList<>()), "onBase", BaseEvent.class, EventPriority.LOW, false);
        ListenerInterceptor ic = rig.interceptor(swap);
        ic.wrap(list);
        list.unregister(P1);
        ListenerInterceptor.RestoreResult r = ic.restore();
        assertEquals(0, r.notRestorable());
        assertEquals(swap ? 1 : 0, r.restored());
        assertEquals(swap ? 0 : 1, r.gone());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void lambdaAndHiddenExecutorsGetIdentities(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        List<String> log = new ArrayList<>();
        Handlers h = new Handlers("lam", log);
        EventExecutor lambda = (l, e) -> log.add("lambda");
        list.register(new RegisteredListener(h, lambda, EventPriority.NORMAL, P1, false));
        reg(list, P1, new Handlers("hid", log), "onSub", SubEvent.class, EventPriority.HIGH, false);
        rig.interceptor(swap).wrap(list);
        fire(new SubEvent(list));
        assertEquals(List.of("lambda", "hid"), log);
        Map<String, Long> c = rig.counts();
        assertEquals(1L, c.get(Handlers.class.getName() + "#onSub"), c.toString());
        String lambdaKey = Handlers.class.getName() + "#" + ListenerInterceptorTest.class.getName();
        assertEquals(1L, c.get(lambdaKey), c.toString());
    }

    @Test
    void identityRecoversMethodFromHiddenExecutorAndFallsBackOtherwise() throws Exception {
        RegisteredListener rl = new RegisteredListener(new Handlers("x", new ArrayList<>()), hidden("onSub", SubEvent.class),
                EventPriority.HIGH, P1, false);
        ListenerIdentity.Identity id = ListenerIdentity.resolve(rl, rl.getExecutor());
        assertTrue(id.fromMethod());
        assertSame(SubEvent.class, id.declaredEvent());
        assertEquals("P1", id.id().plugin());
        assertEquals(Handlers.class.getName(), id.id().declaringClass());
        assertEquals("onSub", id.id().method());
        assertEquals(SubEvent.class.getName(), id.id().eventType());
        assertEquals("HIGH", id.id().priority());

        EventExecutor reflective = new EventExecutor() {
            @Override
            public void execute(Listener l, org.bukkit.event.Event e) {
            }
        };
        ListenerIdentity.Identity fb = ListenerIdentity.resolve(rl, reflective);
        assertFalse(fb.fromMethod());
        assertSame(org.bukkit.event.Event.class, fb.declaredEvent());
        assertEquals(Handlers.class.getName(), fb.id().declaringClass());
        assertEquals(ListenerInterceptorTest.class.getName() + "$1", fb.id().method());
    }

    @Test
    void timedRegisteredListenerIsWrappedByExecutorSwapAndKeepsItsOwnTiming() throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        TimedRegisteredListener t = new TimedRegisteredListener(new Handlers("t", new ArrayList<>()),
                hidden("onBase", BaseEvent.class), EventPriority.NORMAL, P1, false);
        list.register(t);
        ListenerInterceptor ic = rig.interceptor(true);
        assertEquals(1, ic.wrap(list).wrapped());
        fire(new BaseEvent(list));
        assertEquals(1, t.getCount());
        assertEquals(1L, rig.counts().get(Handlers.class.getName() + "#onBase"));
    }

    @Test
    void listReplacementSkipsSubclassesAndCountsThem() throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        list.register(new TimedRegisteredListener(new Handlers("t", new ArrayList<>()),
                hidden("onBase", BaseEvent.class), EventPriority.NORMAL, P1, false));
        ListenerInterceptor ic = rig.interceptor(false);
        ListenerInterceptor.PassResult r = ic.wrap(list);
        assertEquals(0, r.wrapped());
        assertEquals(1, r.skipped());
        assertEquals(1, ic.coverage().skippedSubclass());
    }

    static final class CustomCall extends RegisteredListener {
        boolean called;

        CustomCall(Listener l, EventExecutor e, Plugin p) {
            super(l, e, EventPriority.NORMAL, p, false);
        }

        @Override
        public void callEvent(org.bukkit.event.Event event) {
            called = true; // bypasses the executor
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void customCallEventSubclassIsSkippedAndCounted(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        CustomCall c = new CustomCall(new Handlers("c", new ArrayList<>()), hidden("onBase", BaseEvent.class), P1);
        list.register(c);
        ListenerInterceptor ic = rig.interceptor(swap);
        ListenerInterceptor.PassResult r = ic.wrap(list);
        assertEquals(1, r.skipped());
        assertEquals(1, ic.coverage().skippedCustomCallEvent());
        assertFalse(c.getExecutor() instanceof OphanimTimedExecutor);
        assertSame(c, list.getRegisteredListeners()[0]);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void excludedListenersAreNeverWrapped(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        Handlers h = new Handlers("ours", new ArrayList<>());
        RegisteredListener ours = reg(list, P1, h, "onBase", BaseEvent.class, EventPriority.NORMAL, false);
        ListenerInterceptor ic = new ListenerInterceptor(rig.engine, rig.gate, swap, rl -> rl.getListener() == h);
        assertEquals(0, ic.wrap(list).wrapped());
        assertEquals(1, ic.coverage().skippedExcluded());
        assertFalse(ours.getExecutor() instanceof OphanimTimedExecutor);
    }

    @Test
    void failedSwapFallsBackToListReplacement() throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        List<String> log = new ArrayList<>();
        reg(list, P1, new Handlers("a", log), "onBase", BaseEvent.class, EventPriority.NORMAL, false);
        reg(list, P1, new Handlers("b", log), "onBase", BaseEvent.class, EventPriority.HIGH, false);
        // a field of another class: Field.set on a RegisteredListener throws IllegalArgumentException
        var wrongField = Handlers.class.getDeclaredField("toThrow");
        wrongField.setAccessible(true);
        ListenerInterceptor ic = new ListenerInterceptor(rig.engine, rig.gate, true, rl -> false, wrongField);
        assertEquals(Strategy.EXECUTOR_SWAP, ic.strategy());
        assertEquals(2, ic.wrap(list).wrapped());
        assertEquals(Strategy.LIST_REPLACEMENT, ic.strategy());
        assertTrue(ic.coverage().swapFellBack());
        assertInstanceOf(OphanimRegisteredListener.class, list.getRegisteredListeners()[0]);
        fire(new BaseEvent(list));
        assertEquals(List.of("a", "b"), log);
        assertEquals(2, ic.restore().restored());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void releaseDropsEverythingHeldForAPlugin(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        reg(list, P1, new Handlers("a", new ArrayList<>()), "onBase", BaseEvent.class, EventPriority.LOW, false);
        reg(list, P2, new Handlers("b", new ArrayList<>()), "onBase", BaseEvent.class, EventPriority.HIGH, false);
        ListenerInterceptor ic = rig.interceptor(swap);
        ic.wrap(list);
        assertEquals(2, ic.trackedCount());
        assertEquals(1, ic.release(P1));
        assertEquals(1, ic.trackedCount());
        assertEquals(1, ic.restore().restored());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pruneDropsOnlyListenersThatAreNoLongerRegistered(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        Handlers keep = new Handlers("keep", new ArrayList<>());
        reg(list, P1, keep, "onBase", BaseEvent.class, EventPriority.LOW, false);
        ListenerInterceptor ic = rig.interceptor(swap);
        for (int i = 0; i < 50; i++) {
            Handlers menu = new Handlers("menu", new ArrayList<>());
            reg(list, P1, menu, "onBase", BaseEvent.class, EventPriority.HIGH, false);
            ic.wrap(list);
            list.unregister(menu);
        }
        assertEquals(51, ic.trackedCount());
        assertEquals(50, ic.prune(List.of(list)));
        assertEquals(1, ic.trackedCount());
        assertEquals(0, ic.prune(List.of(list)));
        assertEquals(new ListenerInterceptor.RestoreResult(1, 0, 0), ic.restore());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void recordingOffDoesNotRecordAndOffThreadUsesTheVolatileTwin(boolean swap) throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        List<String> log = java.util.Collections.synchronizedList(new ArrayList<>());
        reg(list, P1, new Handlers("a", log), "onBase", BaseEvent.class, EventPriority.NORMAL, false);
        rig.interceptor(swap).wrap(list);
        rig.gate.setRecording(false);
        fire(new BaseEvent(list));
        assertTrue(rig.counts().isEmpty());
        rig.gate.setRecording(true);
        AtomicReference<Throwable> err = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try {
                fire(new BaseEvent(list));
            } catch (Throwable e) {
                err.set(e);
            }
        });
        t.start();
        t.join();
        assertEquals(null, err.get());
        assertEquals(2, log.size());
        long[] striped = new long[1];
        rig.engine.drainStriped((slot, count, total, max, buckets) -> striped[0] += count);
        assertEquals(1L, striped[0]);
        rig.gate.setRecording(false);
        t = new Thread(() -> {
            try {
                fire(new BaseEvent(list));
            } catch (Throwable e) {
                err.set(e);
            }
        });
        t.start();
        t.join();
        striped[0] = 0;
        rig.engine.drainStriped((slot, count, total, max, buckets) -> striped[0] += count);
        assertEquals(0L, striped[0]);
    }

    @Test
    void recordFailuresNeverReachThePluginAndTripTheGate() throws Exception {
        Rig rig = new Rig();
        int[] trips = {0};
        RecordingGate gate = new RecordingGate(Thread.currentThread(), 3, () -> trips[0]++);
        gate.setRecording(true);
        int[] calls = {0};
        // a null slot makes engine.record fail with a NullPointerException
        OphanimTimedExecutor ex = new OphanimTimedExecutor((l, e) -> calls[0]++, null, org.bukkit.event.Event.class,
                rig.engine, gate);
        HandlerList list = new HandlerList();
        BaseEvent ev = new BaseEvent(list);
        for (int i = 0; i < 5; i++) {
            ex.execute(null, ev);
        }
        assertEquals(5, calls[0]);
        assertEquals(3, gate.failureCount());   // the gate turned recording off after the third failure
        assertTrue(gate.isTripped());
        assertEquals(1, trips[0]);
        assertFalse(gate.isRecordingOnServerThread());
        assertFalse(gate.isRecordingVolatile());
        assertTrue(gate.firstFailure().contains("NullPointerException"));
        gate.setRecording(true);
        assertFalse(gate.isRecordingOnServerThread());
    }

    @Test
    void zeroBytesAllocatedPerCallAfterWarmUp() throws Exception {
        Rig rig = new Rig();
        HandlerList list = new HandlerList();
        List<String> log = new ArrayList<>();
        reg(list, P1, new Handlers("a", log), "onNothing", BaseEvent.class, EventPriority.NORMAL, false);
        reg(list, P1, new Handlers("b", log), "onNothing", BaseEvent.class, EventPriority.HIGH, true);
        BaseEvent ev = new BaseEvent(list);
        for (boolean swap : new boolean[] {true, false}) {
            HandlerList l = new HandlerList();
            reg(l, P1, new Handlers("a", log), "onNothing", BaseEvent.class, EventPriority.NORMAL, false);
            reg(l, P1, new Handlers("b", log), "onNothing", BaseEvent.class, EventPriority.HIGH, true);
            rig.interceptor(swap).wrap(l);
            RegisteredListener[] arr = l.getRegisteredListeners();
            BaseEvent e = new BaseEvent(l);
            for (int i = 0; i < 300_000; i++) {
                for (RegisteredListener rl : arr) {
                    rl.callEvent(e);
                }
                if ((i & 1023) == 0) {
                    rig.engine.tryFlip();
                    rig.engine.drainWindow((MetricEngine_Sink) (s, c, t, m, in, out, b) -> { });
                }
            }
            com.sun.management.ThreadMXBean mx =
                    (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
            long id = Thread.currentThread().threadId();
            mx.getThreadAllocatedBytes(id);
            int n = 2_000_000;
            long before = mx.getThreadAllocatedBytes(id);
            for (int i = 0; i < n; i++) {
                for (RegisteredListener rl : arr) {
                    rl.callEvent(e);
                }
            }
            long after = mx.getThreadAllocatedBytes(id);
            System.out.println("ALLOC strategy=" + (swap ? "swap" : "replace") + " bytes=" + (after - before)
                    + " calls=" + (2L * n));
            assertTrue(after - before <= 256, "allocated " + (after - before) + " bytes over " + (2L * n) + " calls");
        }
        assertNotSame(null, ev);
    }

    private interface MetricEngine_Sink extends me.stella.common.metrics.MetricEngine.WindowSink {
    }
}
