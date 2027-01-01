package life.awordlater.ai.configuration;

@FunctionalInterface
public interface MonotonicClock {

  long nanoTime();
}
