/*
 * Copyright (c) 2021 Toast Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.toasttab.pulseman.scripting

import com.toasttab.pulseman.AppStrings.EXCEPTION
import com.toasttab.pulseman.AppStrings.FAILED_TO_COMPILE_PREDICATE
import com.toasttab.pulseman.AppStrings.GENERATED_CLASS_NOT_SAME_AS_SELECTED
import com.toasttab.pulseman.AppStrings.SCRIPT_RETURNED_NULL
import com.toasttab.pulseman.AppStrings.NO_CLASS_SELECTED
import com.toasttab.pulseman.AppStrings.SUCCESSFULLY_COMPILED_CLASS
import com.toasttab.pulseman.AppStrings.SUCCESSFULLY_COMPILED_PREDICATE
import com.toasttab.pulseman.entities.CompileResult
import com.toasttab.pulseman.entities.SingleSelection
import com.toasttab.pulseman.jars.JarLoader
import com.toasttab.pulseman.pulsar.handlers.PulsarMessageClassInfo
import com.toasttab.pulseman.util.ThreadUtil
import javax.script.ScriptEngine
import javax.script.ScriptEngineManager

/**
 * This handles the generation on messaging classes at run time.
 * It uses the kotlin scripting api and the JSR 223 spec.
 * Some basic examples of how this works can be found here.
 * https://github.com/Kotlin/kotlin-script-examples
 *
 * The final return of any code must contain the class to be serialized.
 */
object KotlinScripting {
    fun compileMessage(
        code: String,
        selectedClass: SingleSelection<PulsarMessageClassInfo>,
        setUserFeedback: (String) -> Unit
    ): CompileResult? {
        val classToGenerate = selectedClass.selected
        if (classToGenerate == null) {
            setUserFeedback(NO_CLASS_SELECTED)
            return null
        }
        try {
            val jarLoader = classToGenerate.getJarLoader()
            return ThreadUtil.run(jarLoader) {
                compile(
                    code = code,
                    classToGenerate = classToGenerate,
                    jarLoader = jarLoader,
                    setUserFeedback = setUserFeedback
                )
            }
        } catch (ex: Throwable) {
            setUserFeedback("$EXCEPTION:\n$ex")
        }
        return null
    }

    fun recompile(
        compileInfo: CompileResult,
        setUserFeedback: (String) -> Unit
    ): CompileResult? {
        with(compileInfo) {
            return ThreadUtil.run(jarLoader) {
                compile(
                    code = code,
                    classToGenerate = classToGenerate,
                    jarLoader = jarLoader,
                    setUserFeedback = setUserFeedback
                )
            }
        }
    }

    private fun compile(
        code: String,
        classToGenerate: PulsarMessageClassInfo,
        jarLoader: JarLoader,
        setUserFeedback: (String) -> Unit
    ): CompileResult? {
        return try {
            val engine: ScriptEngine = ScriptEngineManager(KotlinScripting::class.java.classLoader).getEngineByExtension(KTS_EXTENSION)
            val generatedClass = engine.eval(code)
            if (generatedClass == null) {
                setUserFeedback(SCRIPT_RETURNED_NULL)
                null
            } else if (generatedClass.javaClass.name != classToGenerate.cls.name) {
                setUserFeedback(GENERATED_CLASS_NOT_SAME_AS_SELECTED)
                null
            } else {
                setUserFeedback(SUCCESSFULLY_COMPILED_CLASS)
                CompileResult(
                    code = code,
                    classToGenerate = classToGenerate,
                    jarLoader = jarLoader,
                    bytes = classToGenerate.serialize(generatedClass)
                )
            }
        } catch (ex: Throwable) {
            setUserFeedback("$EXCEPTION:\n$ex")
            return null
        }
    }

    fun compilePredicate(
        code: String,
        jarLoader: JarLoader,
        setUserFeedback: (String) -> Unit
    ): ((Any) -> Boolean)? {
        return try {
            ThreadUtil.run(jarLoader) {
                val engine = ScriptEngineManager(KotlinScripting::class.java.classLoader).getEngineByExtension(KTS_EXTENSION)
                val wrappedCode = "$FILE_SUPPRESS_WARNINGS\n$code"
                @Suppress("UNCHECKED_CAST")
                (engine.eval(wrappedCode) as? Function1<Any, Boolean>)
                    ?.also { setUserFeedback(SUCCESSFULLY_COMPILED_PREDICATE) }
                    ?: run { setUserFeedback(FAILED_TO_COMPILE_PREDICATE); null }
            }
        } catch (ex: Throwable) {
            setUserFeedback("$EXCEPTION:\n$ex")
            null
        }
    }

    private const val KTS_EXTENSION = "kts"
    private const val FILE_SUPPRESS_WARNINGS = "@file:Suppress(\"warnings\")"
}
