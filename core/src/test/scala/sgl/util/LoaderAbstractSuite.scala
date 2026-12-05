package sgl.util

import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}

import org.scalatest.funsuite.AnyFunSuite

import scala.util.{Failure, Success, Try}

/** Tests for a Loader whose body runs on another thread.
  *
  * The tests never sleep. A body that must not finish yet waits on a Gate
  * that the test opens, so checking that a loader is not loaded is
  * deterministic. The test then waits for the loader to complete, which
  * takes as long as the body and no longer. The timeout only stops a broken
  * loader from hanging the test forever.
  */
trait LoaderAbstractSuite extends AnyFunSuite {

  /** A loader that evaluates body on another thread. */
  def makeLoader[A](body: => A): Loader[A]

  private val TimeoutSeconds = 10L

  /** A body waits on the gate until the test opens it. */
  final class Gate {
    private val latch = new CountDownLatch(1)
    def open(): Unit = latch.countDown()
    def await(): Unit =
      if(!latch.await(TimeoutSeconds, TimeUnit.SECONDS))
        throw new IllegalStateException("the gate was never opened")
  }

  /** Waits until the loader completes, and returns its result.
    *
    * Callbacks run in the order they were registered, so the callbacks the
    * test registered before have run when this returns, and the latch makes
    * what they wrote visible to the test thread.
    */
  def awaitLoaded[A](l: Loader[A]): Try[A] = {
    val done = new CountDownLatch(1)
    l.onLoad(_ => done.countDown())
    assert(done.await(TimeoutSeconds, TimeUnit.SECONDS), "the loader did not complete in time")
    l.value.get
  }

  test("onLoad is called when and only when completed") {
    val gate = new Gate
    val l = makeLoader { gate.await(); 42 }

    val seen = new AtomicReference[Try[Int]]()
    l.onLoad(r => seen.set(r))

    assert(seen.get === null)
    assert(!l.isLoaded)

    gate.open()
    assert(awaitLoaded(l) === Success(42))
    assert(seen.get === Success(42))
  }

  test("onLoad registered after completion is called right away") {
    val l = makeLoader(42)
    assert(awaitLoaded(l) === Success(42))

    val seen = new AtomicReference[Try[Int]]()
    l.onLoad(r => seen.set(r))
    assert(seen.get === Success(42))
  }

  test("a failing body completes the loader with the failure") {
    val l = makeLoader[Int](throw new RuntimeException("failed loader"))
    val r = awaitLoaded(l)
    assert(r.isFailure)
    assert(r.failed.get.getMessage === "failed loader")
    assert(l.isFailed)
  }

  test("transform is called with the right result") {
    val gate = new Gate
    val l = makeLoader { gate.await(); 42 }

    val seen = new AtomicReference[Try[Int]]()
    val l2 = l.transform(r => { seen.set(r); r.map(_ + 1) })

    assert(seen.get === null)
    assert(!l2.isLoaded)

    gate.open()
    assert(awaitLoaded(l2) === Success(43))
    assert(seen.get === Success(42))
  }

  test("transform is called with the failure, and can recover from it") {
    val l = makeLoader[Int](throw new RuntimeException("failed loader"))
    val l2 = l.transform {
      case Failure(_) => Success(10)
      case s => s
    }
    assert(awaitLoaded(l2) === Success(10))
  }

  test("transformWith is called with the right result") {
    val first = new Gate
    val second = new Gate
    val l = makeLoader { first.await(); 42 }

    val seen = new AtomicReference[Try[Int]]()
    val l2 = l.transformWith(r => {
      seen.set(r)
      makeLoader { second.await(); r.get + 1 }
    })

    assert(seen.get === null)
    assert(!l2.isLoaded)

    first.open()
    assert(awaitLoaded(l) === Success(42))
    assert(seen.get === Success(42))
    assert(!l2.isLoaded)

    second.open()
    assert(awaitLoaded(l2) === Success(43))
  }

  test("fallbackTo returns the first successful value and ignore follow up loaders") {
    val l1 = makeLoader(42)

    val called = new AtomicBoolean(false)
    val l2 = l1.fallbackTo(makeLoader({
      called.set(true)
      10
    }))
    assert(awaitLoaded(l2) === Success(42))
    assert(!called.get)

    // If we create the loader outside fallbackTo, it will start executing anyway.
    val l3 = makeLoader({
      called.set(true)
      10
    })
    val l4 = l1 fallbackTo l3
    assert(awaitLoaded(l4) === Success(42))
    assert(awaitLoaded(l3) === Success(10))
    assert(called.get)
  }

  test("fallbackTo fallbacks to a successful value after a failed loader") {
    val l1 = makeLoader[Int](throw new RuntimeException("failed loader"))
    val l2 = l1.fallbackTo(makeLoader(10))
    assert(awaitLoaded(l2) === Success(10))
  }

}
