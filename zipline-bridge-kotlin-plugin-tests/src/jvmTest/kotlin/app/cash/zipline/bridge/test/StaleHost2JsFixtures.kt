/*
 * Host-to-JS fixtures whose JNI implementations in `stale_bridge_fixture.cpp` resolve a payload
 * field and a nullable-inline `unbox-impl` method that the runtime host classes do not declare.
 *
 * `convertToJs` is the member `bridge_dispatch.cpp` dispatches to for a host object of an
 * annotated class; its native implementation is hand-written so the missing-member paths report at
 * use time instead of aborting the VM.
 */
package app.cash.zipline.bridge.test

class StaleHost2JsMissingField {
  external fun convertToJs(ctx: Long): Long
}

class StaleHost2JsMissingUnbox {
  external fun convertToJs(ctx: Long): Long
}
