package me.stella.common.utility;

import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class MutableReference<T> {

    private final AtomicReference<T> object = new AtomicReference<>(null);
    private final Object provideLock = new Object();
    private final AtomicReference<Consumer<T>> dispatcher = new AtomicReference<>(null);

    public MutableReference(@Nullable T object) {
        set(object);
    }

    public void registerDispatcher(Consumer<T> listener) {
        dispatcher.compareAndSet(null, listener);
    }

    public static <T> MutableReference<T> of(@Nullable T object) {
        return new MutableReference<>(object);
    }

    public static <T> MutableReference<T> empty() {
        return new MutableReference<>(null);
    }

    public boolean isSet() {
        return this.object.get() != null;
    }

    public void set(@Nullable T object) {
        this.object.set(object);
        Consumer<T> dispatcher = this.dispatcher.get();
        if(object != null && dispatcher != null)
            dispatcher.accept(object);
    }

    public T get() {
        return this.object.get();
    }

    public T provide(Supplier<T> provider) {
        T current = this.object.get();
        if(current != null)
            return current;
        synchronized(this.provideLock) {
            current = this.object.get();
            if(current == null) {
                current = provider.get();
                set(current);
            }
            return current;
        }
    }

    public Optional<T> asOptional() {
        return Optional.ofNullable(this.object.get());
    }

    public void clear() {
        set(null);
    }

    public void cleanupAndClear(Consumer<T> cleanupFunction) {
        T previous = this.object.getAndSet(null);
        if(previous != null)
            cleanupFunction.accept(previous);
    }

    @Override
    public String toString() {
        if(!isSet())
            return "";
        return String.valueOf(this.object.get());
    }

}

