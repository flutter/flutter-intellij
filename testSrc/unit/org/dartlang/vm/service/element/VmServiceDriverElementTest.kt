/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */

package org.dartlang.vm.service.element

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import junit.framework.TestCase

class VmServiceDriverElementTest : TestCase() {

  fun testClosureReceiverOnInstancesAndReferences() {
    val closure = JsonObject().apply {
      addProperty("kind", "Closure")
    }
    assertNull(Instance(closure).closureReceiver)
    assertNull(InstanceRef(closure).closureReceiver)

    closure.add("closureReceiver", JsonObject().apply {
      addProperty("type", "@Instance")
      addProperty("id", "objects/receiver")
      addProperty("kind", "PlainInstance")
    })
    assertEquals("objects/receiver", Instance(closure).closureReceiver?.id)
    assertEquals("objects/receiver", InstanceRef(closure).closureReceiver?.id)
  }

  fun testFunctionOnCodeAndCodeReferences() {
    val code = JsonObject()
    assertNull(Code(code).function)
    assertNull(CodeRef(code).function)

    code.add("function", JsonObject().apply {
      addProperty("type", "@Function")
      addProperty("id", "functions/42")
      addProperty("name", "run")
    })
    assertEquals("functions/42", Code(code).function?.id)
    assertEquals("functions/42", CodeRef(code).function?.id)
  }

  fun testDeprecatedBeingInitializedSentinelRemainsDecodable() {
    val sentinel = Sentinel(JsonObject().apply {
      addProperty("kind", "BeingInitialized")
    })
    assertEquals(SentinelKind.BeingInitialized, sentinel.kind)
  }

  fun testSourceReportRangeBranchCoverage() {
    val range = SourceReportRange(JsonObject().apply {
      add("branchCoverage", JsonObject().apply {
        add("hits", JsonArray().apply { add(5) })
        add("misses", JsonArray().apply { add(8) })
      })
    })

    assertEquals(listOf(5), range.branchCoverage.hits)
    assertEquals(listOf(8), range.branchCoverage.misses)
    assertNull(range.error)
  }

  fun testSourceReportRangeCompilationError() {
    val range = SourceReportRange(JsonObject().apply {
      add("error", JsonObject().apply {
        addProperty("type", "@Error")
        addProperty("id", "objects/42")
        addProperty("message", "Undefined name 'missing'")
      })
    })

    assertEquals("objects/42", range.error.id)
    assertEquals("Undefined name 'missing'", range.error.message)
    assertNull(range.branchCoverage)
  }

  fun testFinalizerKindsOnInstancesAndReferences() {
    for (kind in listOf(InstanceKind.Finalizer, InstanceKind.NativeFinalizer, InstanceKind.FinalizerEntry)) {
      val json = JsonObject().apply { addProperty("kind", kind.name) }
      assertEquals(kind, Instance(json).kind)
      assertEquals(kind, InstanceRef(json).kind)
    }
  }

  fun testFinalizerReferences() {
    val finalizer = instanceWithReferences("Finalizer", "callback", "allEntries")
    assertEquals("objects/callback", finalizer.callback?.id)
    assertEquals("objects/allEntries", finalizer.allEntries?.id)

    val native = instanceWithReferences("NativeFinalizer", "callbackAddress")
    assertEquals("objects/callbackAddress", native.callbackAddress?.id)

    val entry = instanceWithReferences("FinalizerEntry", "value", "token", "detach")
    assertEquals("objects/value", entry.value?.id)
    assertEquals("objects/token", entry.token?.id)
    assertEquals("objects/detach", entry.detach?.id)
  }

  fun testFinalizerReferencesAreOptional() {
    val instance = instanceWithReferences("PlainInstance")
    assertNull(instance.callback)
    assertNull(instance.callbackAddress)
    assertNull(instance.allEntries)
    assertNull(instance.value)
    assertNull(instance.token)
    assertNull(instance.detach)
  }

  private fun instanceWithReferences(kind: String, vararg fields: String): Instance {
    val json = JsonObject().apply { addProperty("kind", kind) }
    for (field in fields) {
      json.add(field, JsonObject().apply {
        addProperty("type", "@Instance")
        addProperty("id", "objects/$field")
      })
    }
    return Instance(json)
  }

  fun `test deprecated TypeRef kind remains decodable`() {
    val json = JsonObject().apply {
      addProperty("kind", "TypeRef")
    }

    assertEquals(InstanceKind.TypeRef, InstanceRef(json).kind)
  }

  fun `test deprecated async stack values remain decodable`() {
    val awaiterFrameJson = JsonObject().apply {
      addProperty("kind", "AsyncActivation")
    }
    val stackJson = JsonObject().apply {
      add("awaiterFrames", JsonArray().apply { add(awaiterFrameJson) })
    }

    val awaiterFrames = Stack(stackJson).awaiterFrames
    assertEquals(1, awaiterFrames.size())
    assertEquals(FrameKind.AsyncActivation, awaiterFrames[0].kind)
  }

  fun `test UserTagKind`() {
    val json = JsonObject().apply {
      addProperty("kind", "UserTag")
    }

    val instanceRef = InstanceRef(json)
    assertEquals(InstanceKind.UserTag, instanceRef.kind)

    val instance = Instance(json)
    assertEquals(InstanceKind.UserTag, instance.kind)
  }

  fun `test label`() {
    val json = JsonObject().apply {
      addProperty("label", "manual-test-tag")
    }

    val instanceRef = InstanceRef(json)
    assertEquals("manual-test-tag", instanceRef.label)

    val instance = Instance(json)
    assertEquals("manual-test-tag", instance.label)
  }

  fun `test IsolateReload event includes isolate group without isolate`() {
    val json = JsonObject().apply {
      addProperty("type", "Event")
      addProperty("kind", "IsolateReload")
      add("isolateGroup", JsonObject().apply {
        addProperty("type", "@IsolateGroup")
        addProperty("id", "isolateGroups/1")
        addProperty("number", "1")
        addProperty("name", "main.dart")
        addProperty("isSystemIsolateGroup", false)
      })
    }

    val event = Event(json)
    val isolateGroup = event.isolateGroup
    assertEquals(EventKind.IsolateReload, event.kind)
    assertEquals("isolateGroups/1", isolateGroup?.id)
    assertEquals("1", isolateGroup?.number)
    assertEquals("main.dart", isolateGroup?.name)
    assertFalse(isolateGroup?.isSystemIsolateGroup ?: true)
    assertNull(event.isolate)
  }

  fun `test event isolate group is optional`() {
    val json = JsonObject().apply {
      addProperty("type", "Event")
      addProperty("kind", "VMUpdate")
    }

    assertNull(Event(json).isolateGroup)
  }

  fun `test function getter and setter flags`() {
    val getterJson = JsonObject().apply {
      addProperty("isGetter", true)
      addProperty("isSetter", false)
    }
    val setterJson = JsonObject().apply {
      addProperty("isGetter", false)
      addProperty("isSetter", true)
    }
    val emptyJson = JsonObject()

    assertTrue(FuncRef(getterJson).isGetter)
    assertFalse(FuncRef(getterJson).isSetter)
    assertFalse(FuncRef(setterJson).isGetter)
    assertTrue(FuncRef(setterJson).isSetter)
    assertFalse(FuncRef(emptyJson).isGetter)
    assertFalse(FuncRef(emptyJson).isSetter)

    assertTrue(Func(getterJson).isGetter)
    assertFalse(Func(getterJson).isSetter)
    assertFalse(Func(setterJson).isGetter)
    assertTrue(Func(setterJson).isSetter)
    assertFalse(Func(emptyJson).isGetter)
    assertFalse(Func(emptyJson).isSetter)
  }

  fun `test TypeParameters are objects`() {
    val json = JsonObject().apply {
      addProperty("type", "TypeParameters")
      addProperty("id", "objects/type-parameters")
      addProperty("fixedId", true)
      addProperty("size", 48)
      add("names", JsonObject().apply {
        addProperty("type", "@Instance")
        addProperty("id", "objects/names")
        addProperty("kind", "List")
      })
    }

    val typeParameters = TypeParameters(json)
    assertEquals("objects/type-parameters", typeParameters.id)
    assertTrue(typeParameters.fixedId)
    assertEquals(48, typeParameters.size)
    assertEquals("objects/names", typeParameters.names.id)
    assertEquals(InstanceKind.List, typeParameters.names.kind)
  }

  fun `test TypeParameters reference is an object reference`() {
    val json = JsonObject().apply {
      addProperty("type", "@TypeParameters")
      addProperty("id", "objects/type-parameters")
      addProperty("fixedId", true)
    }

    val typeParametersRef = TypeParametersRef(json)
    assertEquals("objects/type-parameters", typeParametersRef.id)
    assertTrue(typeParametersRef.fixedId)
  }

  fun `test PerfettoTimeline`() {
    val json = JsonObject().apply {
      addProperty("trace", "AA==")
      addProperty("timeOriginMicros", 3_000_000_000L)
      addProperty("timeExtentMicros", 4_000_000_000L)
    }

    val timeline = PerfettoTimeline(json)
    assertEquals("AA==", timeline.trace)
    assertEquals(3_000_000_000L, timeline.timeOriginMicros)
    assertEquals(4_000_000_000L, timeline.timeExtentMicros)
  }

  fun `test timestamp accessors support long values`() {
    val json = JsonObject().apply {
      addProperty("timestamp", 3_000_000_000L)
    }

    assertEquals(3_000_000_000L, CpuSample(json).timestamp)
    assertEquals(3_000_000_000L, Event(json).timestamp)
    assertEquals(3_000_000_000L, Timestamp(json).timestamp)
  }

  fun `test long accessors handle missing and JsonNull values`() {
    assertMissingAndJsonNull("timestamp") { CpuSample(it).timestamp }
    assertMissingAndJsonNull("timestamp") { Event(it).timestamp }
    assertMissingAndJsonNull("timestamp") { Timestamp(it).timestamp }
    assertMissingAndJsonNull("timeOriginMicros") { PerfettoTimeline(it).timeOriginMicros }
    assertMissingAndJsonNull("timeExtentMicros") { PerfettoTimeline(it).timeExtentMicros }
  }

  fun `test PerfettoCpuSamples`() {
    val json = JsonObject().apply {
      addProperty("samplePeriod", 1_000)
      addProperty("maxStackDepth", 128)
      addProperty("sampleCount", 42)
      addProperty("timeOriginMicros", 3_000_000_000L)
      addProperty("timeExtentMicros", 4_000_000_000L)
      addProperty("pid", 12_345)
      addProperty("samples", "AA==")
    }

    val samples = PerfettoCpuSamples(json)
    assertEquals(1_000, samples.samplePeriod)
    assertEquals(128, samples.maxStackDepth)
    assertEquals(42, samples.sampleCount)
    assertEquals(3_000_000_000L, samples.timeOriginMicros)
    assertEquals(4_000_000_000L, samples.timeExtentMicros)
    assertEquals(12_345, samples.pid)
    assertEquals("AA==", samples.samples)
  }

  fun `test PerfettoCpuSamples with null timestamps`() {
    val json = JsonObject().apply {
      add("timeOriginMicros", JsonNull.INSTANCE)
      add("timeExtentMicros", JsonNull.INSTANCE)
    }

    val samples = PerfettoCpuSamples(json)
    assertEquals(-1L, samples.timeOriginMicros)
    assertEquals(-1L, samples.timeExtentMicros)
  }

  private fun assertMissingAndJsonNull(propertyName: String, accessor: (JsonObject) -> Long) {
    assertEquals(-1L, accessor(JsonObject()))

    val jsonNull = JsonObject().apply {
      add(propertyName, JsonNull.INSTANCE)
    }
    assertEquals(-1L, accessor(jsonNull))
  }
}
