package app.morphe.patches.maps

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val OLD = "Lapp/morphe/extension/maps/patches/PredictiveNavigationVoice;"
private const val NEW = "Lapp/morphe/extension/maps/m1/PredictiveNavigationVoice;"
private const val VERSION = "26.44.06.1006895251"

/** Reuse the existing Phase 9 client. Only the private navigation extension changes. */
@Suppress("unused")
val adapterUpdate = bytecodePatch(
    name = "Lab navigation reader",
    description = "Use indexed recordings for prepared navigation speech in the Phase 9 client.",
    default = false,
) {
    compatibleWith(Compatibility(
        name = "Phase 9 lab client", packageName = "app.morphe.android.apps.maps",
        apkFileType = ApkFileType.APK_REQUIRED, appIconColor = 0x4285F4,
        signatures = setOf("21d68982e22b5d2e69146b70949e1c94a60e3412cf433f66d1b7369d48ab4cf0"),
        targets = listOf(AppTarget(version = VERSION, isExperimental = false, minSdk = 29))
    ))
    extendWith("extensions/maps.mpe")
    execute {
        check(packageMetadata.versionName == VERSION)
        val previous = mutableClassDefBy(OLD)
        val updated = classDefByOrNull(NEW) ?: error("Missing playback extension")
        val names = listOf("setContext", "beginUpcomingPlan", "onUpcomingPlan", "onActiveRoute",
            "onRouteSwitch", "onNavigationStopped", "resolvePlayer")
        for (name in names) {
            val method = previous.methods.single { it.name == name }
            val target = updated.methods.single { it.name == name }
            check(method.parameterTypes == target.parameterTypes && method.returnType == target.returnType)
            val args = method.parameterTypes.joinToString("")
            val call = "$NEW->$name($args)${method.returnType}"
            val n = method.parameterTypes.size
            val invoke = if (n == 0) "invoke-static {}, $call"
                else "invoke-static/range {p0 .. p${n - 1}}, $call"
            val finish = when (method.returnType) {
                "V" -> "return-void"
                "Ljava/lang/Object;" -> "move-result-object p0\nreturn-object p0"
                else -> error("Unexpected navigation interface")
            }
            method.addInstructions(0, "$invoke\n$finish")
        }

        // The old extension's switch callback preceded a shared return label.
        // Move that same callback onto the label so either path reports its result.
        val change = mutableClassDefBy("Lbmbq;").methods.single {
            it.name == "u" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;")
                && it.returnType == "Z"
        }
        val body = requireNotNull(change.implementation)
        val end = body.instructions.withIndex().single { it.value.opcode == Opcode.RETURN }
        check(body.registerCount == 5 && (end.value as OneRegisterInstruction).registerA == 3)
        val prior = body.instructions.elementAt(end.index - 1)
        val callback = (prior as ReferenceInstruction).reference as MethodReference
        check(prior.opcode == Opcode.INVOKE_STATIC && callback.definingClass == OLD &&
            callback.name == "onRouteSwitch")
        change.replaceInstruction(end.index - 1, "nop")
        change.replaceInstruction(end.index,
            "invoke-static {v3, v4}, $OLD->onRouteSwitch(ZLjava/lang/Object;)V")
        change.addInstruction(end.index + 1, "return v3")

        check(updated.methods.any { it.name == "onRouteTaken" })
        val offRoute = mutableClassDefBy("Lbmbq;").methods.single {
            it.name == "l" && it.returnType == "Lbmbp;" && it.parameterTypes.isEmpty()
        }
        val taken = requireNotNull(offRoute.implementation).instructions.withIndex().single {
            it.value.opcode == Opcode.IPUT_OBJECT &&
                (it.value as ReferenceInstruction).reference.toString() == "Lbmbq;->a:Lbluv;"
        }
        val alternative = (taken.value as TwoRegisterInstruction).registerA
        offRoute.addInstruction(taken.index + 1,
            "invoke-static/range {v$alternative .. v$alternative}, $NEW->onRouteTaken(Ljava/lang/Object;)V")

        keepPhoneGuidance(mutableClassDefBy("Ltro;").methods.single {
            it.name == "c" && it.parameterTypes.map(CharSequence::toString) == listOf("Lbwri;")
        })
    }
}
