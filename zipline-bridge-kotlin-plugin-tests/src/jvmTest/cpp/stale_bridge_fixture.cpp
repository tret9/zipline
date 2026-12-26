// Hand-written bridge fixtures that model a compiled bridge and a runtime host class out of
// sync. Each JS-to-host entry repeats what a generated converter does, but resolves one member
// which the runtime class does not declare; the host-to-JS pair does the same for a payload field
// and a nullable-inline unbox-impl method.
#include <jni.h>
#include <jsi/jsi.h>
#include <cstring>
#include <string>

#include "bridge_dispatch.h"

namespace jsi = facebook::jsi;

// ---------------------------------------------------------------------------
// test.stale.MissingClass: the class itself is absent at load.
// ---------------------------------------------------------------------------

static jclass _stale_missing_class_cls = NULL;

static void test_stale_MissingClass_init(JNIEnv *env) {
  jclass local = jsiFindClassQuiet(env, "test/stale/MissingClass");
  if (local == NULL) {
    _stale_missing_class_cls = NULL;
    return;
  }
  _stale_missing_class_cls = (jclass)env->NewGlobalRef(local);
  env->DeleteLocalRef(local);
}

static jobject test_stale_MissingClass_toJavaObjectInner(JNIEnv *env, jsi::Runtime &rt,
                                                         const jsi::Value &jsObj) {
  (void)rt;
  (void)jsObj;
  if (_stale_missing_class_cls == NULL) {
    jsiThrowClassInitFailed(env, "test.stale.MissingClass");
    return NULL;
  }
  return NULL;
}

static jobject test_stale_MissingClass_toJavaObject(JNIEnv *env, jsi::Runtime &rt,
                                                    const jsi::Value &jsObj) {
  try {
    return test_stale_MissingClass_toJavaObjectInner(env, rt, jsObj);
  } catch (const jsi::JSIException &e) {
    jsiThrowBridgeEscape(env, "test.stale.MissingClass", e.what());
    return NULL;
  } catch (const std::exception &e) {
    jsiThrowBridgeEscape(env, "test.stale.MissingClass", e.what());
    return NULL;
  }
}

// ---------------------------------------------------------------------------
// test.stale.MissingCtor: the class is found, the constructor is not.
// ---------------------------------------------------------------------------

static jclass _stale_missing_ctor_cls = NULL;
static jmethodID _stale_missing_ctor_ctor = NULL;

static void test_stale_MissingCtor_init(JNIEnv *env) {
  jclass local = jsiFindClassQuiet(env, "app/cash/zipline/bridge/test/BridgedData");
  if (local == NULL) {
    _stale_missing_ctor_cls = NULL;
    return;
  }
  _stale_missing_ctor_cls = (jclass)env->NewGlobalRef(local);
  env->DeleteLocalRef(local);
  _stale_missing_ctor_ctor =
      jsiGetMethodIdQuiet(env, _stale_missing_ctor_cls, "<init>", "(Ljava/lang/Thread;)V");
}

static jobject test_stale_MissingCtor_toJavaObjectInner(JNIEnv *env, jsi::Runtime &rt,
                                                         const jsi::Value &jsObj) {
  (void)rt;
  (void)jsObj;
  if (_stale_missing_ctor_cls == NULL) {
    jsiThrowClassInitFailed(env, "app.cash.zipline.bridge.test.BridgedData");
    return NULL;
  }
  if (_stale_missing_ctor_ctor == NULL) {
    jsiThrowMemberMissing(env, "app.cash.zipline.bridge.test.BridgedData",
                          "<init>(Ljava/lang/Thread;)V");
    return NULL;
  }
  return NULL;
}

static jobject test_stale_MissingCtor_toJavaObject(JNIEnv *env, jsi::Runtime &rt,
                                                    const jsi::Value &jsObj) {
  try {
    return test_stale_MissingCtor_toJavaObjectInner(env, rt, jsObj);
  } catch (const jsi::JSIException &e) {
    jsiThrowBridgeEscape(env, "test.stale.MissingCtor", e.what());
    return NULL;
  } catch (const std::exception &e) {
    jsiThrowBridgeEscape(env, "test.stale.MissingCtor", e.what());
    return NULL;
  }
}

// ---------------------------------------------------------------------------
// test.stale.MissingOuter$Companion: the outer class is absent.
// ---------------------------------------------------------------------------

static jclass _stale_missing_outer_cls = NULL;
static jclass _stale_companion_cls = NULL;
static jfieldID _stale_companion_field = NULL;

static void test_stale_MissingOuter_Companion_init(JNIEnv *env) {
  jclass outerLocal = jsiFindClassQuiet(env, "test/stale/MissingOuter");
  if (outerLocal == NULL) {
    _stale_missing_outer_cls = NULL;
    _stale_companion_cls = NULL;
    _stale_companion_field = NULL;
    return;
  }
  _stale_missing_outer_cls = (jclass)env->NewGlobalRef(outerLocal);
  env->DeleteLocalRef(outerLocal);

  jclass local = jsiFindClassQuiet(env, "test/stale/MissingOuter$Companion");
  if (local == NULL) {
    _stale_companion_cls = NULL;
    _stale_companion_field = NULL;
    return;
  }
  _stale_companion_cls = (jclass)env->NewGlobalRef(local);
  env->DeleteLocalRef(local);
  _stale_companion_field = jsiGetStaticFieldIdQuiet(
      env, _stale_missing_outer_cls, "Companion", "Ltest/stale/MissingOuter$Companion;");
}

static jobject test_stale_MissingOuter_Companion_toJavaObjectInner(JNIEnv *env, jsi::Runtime &rt,
                                                                   const jsi::Value &jsObj) {
  (void)rt;
  (void)jsObj;
  if (_stale_missing_outer_cls == NULL) {
    jsiThrowClassInitFailed(env, "test.stale.MissingOuter");
    return NULL;
  }
  if (_stale_companion_cls == NULL) {
    jsiThrowClassInitFailed(env, "test.stale.MissingOuter.Companion");
    return NULL;
  }
  if (_stale_companion_field == NULL) {
    jsiThrowMemberMissing(env, "test.stale.MissingOuter",
                          "Companion:Ltest/stale/MissingOuter$Companion;");
    return NULL;
  }
  return env->GetStaticObjectField(_stale_missing_outer_cls, _stale_companion_field);
}

static jobject test_stale_MissingOuter_Companion_toJavaObject(JNIEnv *env, jsi::Runtime &rt,
                                                              const jsi::Value &jsObj) {
  try {
    return test_stale_MissingOuter_Companion_toJavaObjectInner(env, rt, jsObj);
  } catch (const jsi::JSIException &e) {
    jsiThrowBridgeEscape(env, "test.stale.MissingOuter.Companion", e.what());
    return NULL;
  } catch (const std::exception &e) {
    jsiThrowBridgeEscape(env, "test.stale.MissingOuter.Companion", e.what());
    return NULL;
  }
}

// ---------------------------------------------------------------------------
// test.stale.MissingMaskedCtor: the full constructor is present, the synthetic masked one is not.
// ---------------------------------------------------------------------------

static jclass _stale_masked_ctor_cls = NULL;
static jmethodID _stale_masked_ctor_ctor = NULL;
static jmethodID _stale_masked_ctor_ctor_default = NULL;

static void test_stale_MissingMaskedCtor_init(JNIEnv *env) {
  jclass local = jsiFindClassQuiet(env, "app/cash/zipline/bridge/test/BridgedData");
  if (local == NULL) {
    _stale_masked_ctor_cls = NULL;
    return;
  }
  _stale_masked_ctor_cls = (jclass)env->NewGlobalRef(local);
  env->DeleteLocalRef(local);
  _stale_masked_ctor_ctor =
      jsiGetMethodIdQuiet(env, _stale_masked_ctor_cls, "<init>", "(ILjava/lang/String;ZD)V");
  _stale_masked_ctor_ctor_default = jsiGetMethodIdQuiet(
      env, _stale_masked_ctor_cls, "<init>",
      "(ILjava/lang/String;ZDILkotlin/jvm/internal/DefaultConstructorMarker;)V");
}

static jobject test_stale_MissingMaskedCtor_toJavaObjectInner(JNIEnv *env, jsi::Runtime &rt,
                                                              const jsi::Value &jsObj) {
  if (_stale_masked_ctor_cls == NULL) {
    jsiThrowClassInitFailed(env, "app.cash.zipline.bridge.test.BridgedData");
    return NULL;
  }
  if (_stale_masked_ctor_ctor == NULL) {
    jsiThrowMemberMissing(env, "app.cash.zipline.bridge.test.BridgedData",
                          "<init>(ILjava/lang/String;ZD)V");
    return NULL;
  }

  jsi::Value js_id = jsObj.asObject(rt).getProperty(rt, "id");
  jint java_id;
  {
    int tag_id = jsi_value_tag(rt, js_id);
    if (tag_id != 0 && tag_id != 7) {
      jsiThrowFieldMismatch(env, "app.cash.zipline.bridge.test.BridgedData", "id", "a number",
                            tag_id);
      return NULL;
    }
    java_id = (jint)jsi_value_get_int(js_id);
  }

  jsi::Value js_name = jsObj.asObject(rt).getProperty(rt, "name");
  jstring java_name;
  {
    int tag_name = jsi_value_tag(rt, js_name);
    if (tag_name != 4) {
      jsiThrowFieldMismatch(env, "app.cash.zipline.bridge.test.BridgedData", "name", "a string",
                            tag_name);
      return NULL;
    }
    std::string str_name = js_name.asString(rt).utf8(rt);
    java_name = zipline::utf8ToJniString(env, str_name);
  }

  jsi::Value js_active = jsObj.asObject(rt).getProperty(rt, "active");
  jboolean java_active;
  {
    int tag_active = jsi_value_tag(rt, js_active);
    if (tag_active != 1) {
      jsiThrowFieldMismatch(env, "app.cash.zipline.bridge.test.BridgedData", "active", "a boolean",
                            tag_active);
      return NULL;
    }
    java_active = (jboolean)js_active.asBool();
  }

  // The last parameter may be omitted: its mask bit selects the synthetic constructor.
  jsi::Value js_ratio = jsObj.asObject(rt).getProperty(rt, "ratio");
  bool use_default_ratio = js_ratio.isUndefined();
  jdouble java_ratio = 0;
  if (!use_default_ratio) {
    int tag_ratio_d = jsi_value_tag(rt, js_ratio);
    if (tag_ratio_d == JS_TAG_FLOAT64) {
      java_ratio = (jdouble)jsi_value_get_float64(js_ratio);
    } else if (tag_ratio_d == JS_TAG_INT) {
      java_ratio = (jdouble)jsi_value_get_int(js_ratio);
    } else {
      jsiThrowFieldMismatch(env, "app.cash.zipline.bridge.test.BridgedData", "ratio", "a number",
                            tag_ratio_d);
      return NULL;
    }
  }

  int default_mask0 = (use_default_ratio ? 8 : 0);
  if (default_mask0 != 0 && _stale_masked_ctor_ctor_default == NULL) {
    jsiThrowMemberMissing(
        env, "app.cash.zipline.bridge.test.BridgedData",
        "<init>(ILjava/lang/String;ZDILkotlin/jvm/internal/DefaultConstructorMarker;)V");
    return NULL;
  }
  jobject result =
      default_mask0 == 0
          ? env->NewObject(_stale_masked_ctor_cls, _stale_masked_ctor_ctor, java_id, java_name,
                           java_active, java_ratio)
          : env->NewObject(_stale_masked_ctor_cls, _stale_masked_ctor_ctor_default, java_id,
                           java_name, java_active, java_ratio, default_mask0, (jobject)NULL);
  if (env->ExceptionCheck()) return NULL;
  return result;
}

static jobject test_stale_MissingMaskedCtor_toJavaObject(JNIEnv *env, jsi::Runtime &rt,
                                                         const jsi::Value &jsObj) {
  try {
    return test_stale_MissingMaskedCtor_toJavaObjectInner(env, rt, jsObj);
  } catch (const jsi::JSIException &e) {
    jsiThrowBridgeEscape(env, "test.stale.MissingMaskedCtor", e.what());
    return NULL;
  } catch (const std::exception &e) {
    jsiThrowBridgeEscape(env, "test.stale.MissingMaskedCtor", e.what());
    return NULL;
  }
}

// ---------------------------------------------------------------------------
// Host-to-JS: a payload field the runtime class does not declare.
// ---------------------------------------------------------------------------

static jclass _stale_h2j_missing_field_cls = NULL;
static jfieldID _stale_h2j_fld_missing = NULL;

static void test_stale_StaleHost2JsMissingField_init(JNIEnv *env) {
  jclass local = jsiFindClassQuiet(env, "app/cash/zipline/bridge/test/BridgedData");
  if (local == NULL) {
    _stale_h2j_missing_field_cls = NULL;
    return;
  }
  _stale_h2j_missing_field_cls = (jclass)env->NewGlobalRef(local);
  env->DeleteLocalRef(local);
  _stale_h2j_fld_missing = jsiGetFieldIdQuiet(env, _stale_h2j_missing_field_cls, "missing", "I");
}

extern "C" JNIEXPORT jlong JNICALL
Java_app_cash_zipline_bridge_test_StaleHost2JsMissingField_convertToJs(JNIEnv *env, jobject self,
                                                                      jlong rtPtr) {
  test_stale_StaleHost2JsMissingField_init(env);
  if (_stale_h2j_missing_field_cls == NULL) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),
                  "host2js: the JVM class app.cash.zipline.bridge.test.BridgedData is missing");
    return 0;
  }
  jsi::Runtime &rt = *reinterpret_cast<jsi::Runtime *>(rtPtr);
  try {
    jsi::Value result = jsiHost2JsNewObject(env, rt, "app.cash.zipline.bridge.test.BridgedData");
    if (env->ExceptionCheck()) return 0;
    if (_stale_h2j_fld_missing == NULL) {
      env->ThrowNew(
          env->FindClass("java/lang/IllegalStateException"),
          "host2js: the host class app.cash.zipline.bridge.test.BridgedData has no field "
          "'missing:I'; the compiled bridge and the host class are out of sync");
      return 0;
    }
    jsiHost2JsDefineProperty(rt, result, "missing",
                             jsi::Value(static_cast<double>(env->GetIntField(self, _stale_h2j_fld_missing))));
    return static_cast<jlong>(reinterpret_cast<intptr_t>(new jsi::Value(std::move(result))));
  } catch (const jsi::JSError &e) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), e.getMessage().c_str());
    return 0;
  } catch (const std::exception &e) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), e.what());
    return 0;
  }
}

// ---------------------------------------------------------------------------
// Host-to-JS: an unbox-impl method the inline class does not declare.
// ---------------------------------------------------------------------------

static jclass _stale_h2j_missing_unbox_cls = NULL;
static jfieldID _stale_h2j_fld_boxed = NULL;
static jmethodID _stale_h2j_unbox = NULL;

static void test_stale_StaleHost2JsMissingUnbox_init(JNIEnv *env) {
  jclass local = jsiFindClassQuiet(env, "app/cash/zipline/bridge/test/BridgedData");
  if (local == NULL) {
    _stale_h2j_missing_unbox_cls = NULL;
    return;
  }
  _stale_h2j_missing_unbox_cls = (jclass)env->NewGlobalRef(local);
  env->DeleteLocalRef(local);
  // A String field stands in for the boxed inline-class field: only the cached method ID matters.
  _stale_h2j_fld_boxed =
      jsiGetFieldIdQuiet(env, _stale_h2j_missing_unbox_cls, "name", "Ljava/lang/String;");
  jclass inlineCls = jsiFindClassQuiet(env, "app/cash/zipline/bridge/test/BridgedInline");
  if (inlineCls != NULL) {
    // A signature BridgedInline does not declare.
    _stale_h2j_unbox = jsiGetMethodIdQuiet(env, inlineCls, "unbox-impl", "()D");
    env->DeleteLocalRef(inlineCls);
  }
}

extern "C" JNIEXPORT jlong JNICALL
Java_app_cash_zipline_bridge_test_StaleHost2JsMissingUnbox_convertToJs(JNIEnv *env, jobject self,
                                                                      jlong rtPtr) {
  test_stale_StaleHost2JsMissingUnbox_init(env);
  if (_stale_h2j_missing_unbox_cls == NULL) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),
                  "host2js: the JVM class app.cash.zipline.bridge.test.BridgedData is missing");
    return 0;
  }
  jsi::Runtime &rt = *reinterpret_cast<jsi::Runtime *>(rtPtr);
  try {
    jsi::Value result = jsiHost2JsNewObject(env, rt, "app.cash.zipline.bridge.test.BridgedData");
    if (env->ExceptionCheck()) return 0;
    if (_stale_h2j_fld_boxed == NULL) {
      env->ThrowNew(
          env->FindClass("java/lang/IllegalStateException"),
          "host2js: the host class app.cash.zipline.bridge.test.BridgedData has no field "
          "'name:Ljava/lang/String;'; the compiled bridge and the host class are out of sync");
      return 0;
    }
    {
      if (_stale_h2j_unbox == NULL) {
        env->ThrowNew(
            env->FindClass("java/lang/IllegalStateException"),
            "host2js: the host class app.cash.zipline.bridge.test.BridgedInline has no member "
            "'unbox-impl()D'; the compiled bridge and the host class are out of sync");
        return 0;
      }
      jobject b = env->GetObjectField(self, _stale_h2j_fld_boxed);
      if (b != NULL) {
        env->CallDoubleMethod(b, _stale_h2j_unbox);
        env->DeleteLocalRef(b);
      }
    }
    return static_cast<jlong>(reinterpret_cast<intptr_t>(new jsi::Value(std::move(result))));
  } catch (const jsi::JSError &e) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), e.getMessage().c_str());
    return 0;
  } catch (const std::exception &e) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), e.what());
    return 0;
  }
}

// ---------------------------------------------------------------------------
// Registration: mirrors what a generated bridge file does at load.
// ---------------------------------------------------------------------------

__attribute__((used, constructor))
void test_stale_bridge_fixture_register(void) {
  addBridgeInit(test_stale_MissingClass_init);
  addBridgeEntry("test.stale.MissingClass", test_stale_MissingClass_toJavaObject);
  addBridgeInit(test_stale_MissingCtor_init);
  addBridgeEntry("test.stale.MissingCtor", test_stale_MissingCtor_toJavaObject);
  addBridgeInit(test_stale_MissingOuter_Companion_init);
  addBridgeEntry("test.stale.MissingOuter$Companion", test_stale_MissingOuter_Companion_toJavaObject);
  addBridgeInit(test_stale_MissingMaskedCtor_init);
  addBridgeEntry("test.stale.MissingMaskedCtor", test_stale_MissingMaskedCtor_toJavaObject);
}
