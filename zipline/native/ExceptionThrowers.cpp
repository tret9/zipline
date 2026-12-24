/*
 * Copyright (C) 2019 Square, Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
#include "ExceptionThrowers.h"
#include "JniUtf8.h"

#include <cstdarg>
#include <cstdio>

#include "ContextJni.h"

void throwJavaException(JNIEnv* env, const char* exceptionClass, const char* fmt, ...) {
  // Raising a second exception while one is already pending is not a way to report the failure: the
  // pending one is what the caller of this frame sees, and on Android the JNI calls below abort the
  // process outright while it is pending.
  if (env->ExceptionCheck()) return;
  char msg[512];
  va_list args;
  va_start(args, fmt);
  vsnprintf(msg, sizeof(msg), fmt, args);
  va_end(args);
  jclass cls = env->FindClass(exceptionClass);
  if (cls == nullptr) {
    // FindClass left its own throwable (NoClassDefFoundError) pending; that is what surfaces.
    return;
  }
  env->ThrowNew(cls, msg);
  env->DeleteLocalRef(cls);
}

void throwJsExceptionFmt(JNIEnv* env, const ContextJni* context, const char* fmt, ...) {
  // As above: the exception already pending is the one the caller has to see.
  if (env->ExceptionCheck()) return;
  char msg[512];
  va_list args;
  va_start(args, fmt);
  vsnprintf(msg, sizeof(msg), fmt, args);
  va_end(args);
  jstring jMessage = zipline::utf8ToJniString(env, msg);
  if (env->ExceptionCheck()) return;
  jobject exception = env->NewObject(context->jsExceptionClass,
                                     context->jsExceptionConstructor,
                                     jMessage,
                                     nullptr);
  env->DeleteLocalRef(jMessage);
  if (exception == nullptr) return;
  env->Throw(static_cast<jthrowable>(exception));
  env->DeleteLocalRef(exception);
}
