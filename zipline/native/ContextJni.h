#ifndef ZIPLINE_CONTEXT_JNI_H
#define ZIPLINE_CONTEXT_JNI_H

#include "DirectChange.h"
#include "hermes-core.h"

#include <cstdint>
#include <jni.h>
#include <memory>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

namespace jsi = facebook::jsi;
namespace hermes_vm = hermes::vm;

class ContextJni;

class ContextJni : public ContextBase {
 public:
  // forceEagerCompilation disables lazy compilation so CDP breakpoints bind
  // in runtime-compiled source (set when the CDP debug server is enabled).
  explicit ContextJni(JNIEnv* env, bool forceEagerCompilation = false);
  ~ContextJni() override;

  jsi::String toJsString(const std::string& str) override;
  std::string toCppString(const jsi::String& str) override;
  void throwJsException(const std::string& message) override;
  void throwJsError(facebook::jsi::JSError& error) override;

  // ----- JS / bytecode lifecycle.
  jobject execute(JNIEnv* env, jbyteArray byteCode, jstring fileName);
  jobject evaluate(JNIEnv* env, jstring source, jstring fileName);
  jbyteArray compile(JNIEnv* env, jstring source, jstring file,
                     jstring sourceMap);

  // ----- Configuration.
  jobject memoryUsage(JNIEnv* env);
  void gc(JNIEnv* env);

  // ----- Bridged call channels.
  InboundCallChannel* getInboundCallChannel(JNIEnv* env, jstring name);
  void setOutboundCallChannel(JNIEnv* env, jstring name, jobject callChannel);

  // ----- Helpers used by InboundCallChannel / OutboundCallChannel.
  jstring toJavaString(JNIEnv* env, const std::string& utf8) const;
  jstring toJavaString(JNIEnv* env, const jsi::String& s) const;
  std::string toCppString(JNIEnv* env, jstring javaString) const;
  jsi::String toJsString(JNIEnv* env, jstring javaString) const;
  jobject toJavaObject(JNIEnv* env, const jsi::Value& value,
                       bool throwOnUnsupportedType = true);
  // The converter without the C++ landing pad. Internal recursion uses this so a nested
  // decode failure is reported once, at the outermost boundary, by toJavaObject.
  jobject toJavaObjectUnchecked(JNIEnv* env, const jsi::Value& value,
                               bool throwOnUnsupportedType);
  void throwJsException(JNIEnv* env, jsi::JSError& error);
  jsi::Value throwJavaExceptionFromJs(JNIEnv* env);
  // Drops any stashed Java throwable without re-throwing it. Top-level entries call this when they
  // return, so an exception that guest code caught and swallowed does not outlive its turn.
  void clearPendingJavaException(JNIEnv* env);

  // True when [error] is the JS error object thrown for the currently stashed Java throwable;
  // false when guest code caught that error and a different error is now escaping.
  bool isStashedJavaError(const jsi::JSError& error) override;
  // Scopes the stash to one entry point: moves whatever the turn before it left behind out of the
  // way on entry, and drops what this turn stashed but never re-threw on every return path. A
  // re-entrant turn (the host called back out of guest JavaScript, which called the host again)
  // starts with a clean stash and hands the outer turn's stash back on exit, so an inner failure
  // can neither consume nor clobber an outer throwable that is still unwinding.
  struct ClearStashedJavaException {
    ContextJni* context;
    JNIEnv* env;
    jthrowable saved;
    uint64_t savedToken;
    ClearStashedJavaException(ContextJni* context, JNIEnv* env);
    ~ClearStashedJavaException();
    ClearStashedJavaException(const ClearStashedJavaException&) = delete;
    ClearStashedJavaException& operator=(const ClearStashedJavaException&) = delete;
  };
  // Re-throws the stashed Java throwable verbatim on [env] and clears the stash. Returns false
  // when nothing was stashed.
  bool throwPendingJavaException(JNIEnv* env);

  bool hasPendingPlatformException() override;

  // ----- Host to guest calls (direct events).
  // Whether globalThis[name] is a callable function. The host probes before it takes a direct
  // path, so a guest that cannot receive direct events falls back to serialization.
  jboolean hasGlobalFunction(JNIEnv* env, jstring name);
  // Call globalThis[name](args...), converting each argument host->JS and the result JS->host.
  // [argsList] is a java.util.List of arguments, or null for a no-argument call.
  jobject callGuestFunction(JNIEnv* env, jstring name, jobject argsList);

  // Stashed Java throwable from a host-function call. Set by
  // throwJavaExceptionFromJs (after ExceptionClear), consumed and reset
  // by throwJsException when the wrapping JS error is observed.
  jthrowable pendingJavaException;
  // Identity of the stash: the token is embedded in the JS Error object thrown for
  // pendingJavaException so the outer boundary can tell that exact error still escaping from a
  // new JS error thrown after the guest caught the stashed one. 0 means no token.
  uint64_t pendingJavaExceptionToken = 0;
  uint64_t nextJavaExceptionToken = 0;
  // Nesting depth of the entry points below: 0 at the top level, > 0 while a host callback
  // re-enters the engine on this same thread. Only the JS thread touches it.
  int turnDepth = 0;

  JNIEnv* getEnv() const;

  // Cached JNI references used by throwers and the value converter.
  JavaVM* javaVm;
  const jint jniVersion;

  // Thread the engine was created on (the Zipline dispatcher thread). Engine
  // APIs that touch the runtime (heap sampling, heap snapshots) must run on
  // this thread; used to log a warning when they don't.
  std::thread::id jsThreadId;

  // Hermes runtime configuration snapshot (shared Zipline defaults from
  // HermesCore_makeRuntimeConfig) — memoryUsage() reports its heap sizes.
  hermes::vm::RuntimeConfig runtimeConfig;

  // ----- Cached JNI method / class refs.
  jclass booleanClass;
  jclass integerClass;
  jclass doubleClass;
  jclass longClass;
  jclass objectClass;
  jclass stringClass;
  jclass memoryUsageClass;
  jstring stringUtf8;
  jclass jsExceptionClass;
  jmethodID booleanValueOf;
  jmethodID integerValueOf;
  jmethodID doubleValueOf;
  jmethodID longValueOf;
  jmethodID stringGetBytes;
  jmethodID stringConstructor;
  jmethodID jsExceptionConstructor;

  // Direct Bridge Changes support.
  // Stateless JsonElement factories on the DirectBridge companion (still @JvmStatic).
  jclass directBridgeClass = nullptr;
  jmethodID directBridgeJsonPrimitiveString = nullptr;
  jmethodID directBridgeJsonPrimitiveInt = nullptr;
  jmethodID directBridgeJsonPrimitiveLong = nullptr;
  jmethodID directBridgeJsonPrimitiveDouble = nullptr;
  jmethodID directBridgeJsonPrimitiveBoolean = nullptr;
  jmethodID directBridgeJsonNull = nullptr;
  jmethodID directBridgeCreateJsonArray = nullptr;
  jmethodID directBridgeCreateJsonObject = nullptr;
  jclass arrayListClass = nullptr;
  jmethodID arrayListInit = nullptr;
  jmethodID arrayListInitWithCapacity = nullptr;
  jmethodID arrayListAdd = nullptr;

  // Per-session DirectChangeSink (global ref owned by this context). All change
  // delivery goes through this instance, so concurrent sessions never route
  // changes into each other's UI.
  jobject directChangeSink = nullptr;
  jmethodID directSinkCreateCreate = nullptr;
  jmethodID directSinkCreatePropertyChange = nullptr;
  jmethodID directSinkCreateModifierChange = nullptr;
  jmethodID directSinkCreateAdd = nullptr;
  jmethodID directSinkCreateRemove = nullptr;
  jmethodID directSinkCreateMove = nullptr;
  jmethodID directSinkCreateBridgeChange = nullptr;
  jmethodID directSinkSetRemoveDetach = nullptr;
  jmethodID directSinkSendBatch = nullptr;
  jmethodID directSinkSendChanges = nullptr;

  // kotlin.Pair for modifier elements.
  jclass pairClass = nullptr;
  jmethodID pairInit = nullptr;

  std::vector<DirectChange> pendingChanges;

  void cacheDirectBridgeMethods(JNIEnv* env);
  void cacheDirectChangeSink(jobject sink);
  // Returns true when the change was handed to the sink (the caller must still check for an
  // exception the sink call itself left pending). Returns false when the change failed earlier
  // and that failure is already reported, with the exception kept pending for the caller.
  bool dispatchChangeToSink(JNIEnv* env, const DirectChange& ch);
  void deleteBridgeRefs(JNIEnv* env);
  jobject jsValueToJsonElement(JNIEnv* env, const jsi::Value& val);
  jobject jsArrayToJsonElement(JNIEnv* env, const jsi::Value& val);
  jobject jsObjectToJsonElement(JNIEnv* env, const jsi::Value& val);
  void flushPendingBatch(JNIEnv* env, int toFlush);
  void finishFlushPending(JNIEnv* env);
  // Publishes the direct-changes host functions on globalThis. The caller holds the turn guard and
  // the landing pad: every setProperty here runs a guest setter if one was installed.
  void installDirectChangesChannel();
  void initDirectChangesChannel(JNIEnv* env, jobject directChangeSink);

  std::unordered_map<std::string, jclass> globalReferences;
};

#endif  // ZIPLINE_CONTEXT_JNI_H
