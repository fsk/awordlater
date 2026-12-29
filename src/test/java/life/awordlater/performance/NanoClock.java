package life.awordlater.performance;

@FunctionalInterface
interface NanoClock {

  long nanoTime();

  static NanoClock system() {
    return System::nanoTime;
  }
}
