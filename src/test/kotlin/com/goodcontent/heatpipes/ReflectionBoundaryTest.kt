package com.goodcontent.heatpipes

import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Handle
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes.*
import org.objectweb.asm.Type
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReflectionBoundaryTest {
    private val sourceMarkers = listOf(
        "java.lang.reflect", "kotlin.reflect", "Class.forName(", ".getMethod(",
        ".getDeclaredMethod(", ".getField(", ".getDeclaredField(", ".getConstructor(",
        ".getDeclaredConstructor(", ".setAccessible(", ".trySetAccessible(",
        "Proxy.newProxyInstance(", "MethodHandles", "VarHandle", "sun.misc.Unsafe",
        "jdk.internal.misc.Unsafe",
    )
    private val reflectiveClassMembers = setOf("forName", "getMethod", "getMethods", "getDeclaredMethod", "getDeclaredMethods",
        "getField", "getFields", "getDeclaredField", "getDeclaredFields", "getConstructor", "getConstructors",
        "getDeclaredConstructor", "getDeclaredConstructors", "newInstance")

    @Test
    fun `production source does not use reflection`() {
        for (root in listOf(Path.of("src/main/java"), Path.of("src/main/kotlin")).filter(Files::isDirectory)) {
            Files.walk(root).use { files ->
                files.filter(Files::isRegularFile)
                    .filter { it.toString().endsWith(".java") || it.toString().endsWith(".kt") }
                    .forEach { file ->
                        val source = Files.readString(file)
                        sourceMarkers.forEach { marker -> assertFalse(source.contains(marker), "$file: $marker") }
                    }
            }
        }
    }

    @Test
    fun `compiled production classes do not reference reflection`() {
        val directories = listOf(Path.of("build/classes/kotlin/main"), Path.of("build/classes/java/main")).filter(Files::isDirectory)
        assertTrue(directories.isNotEmpty(), "Compiled main classes are required for the bytecode check")
        for (root in directories) Files.walk(root).use { files ->
            files.filter(Files::isRegularFile).filter { it.toString().endsWith(".class") }.forEach { file ->
                val references = reflectionReferences(Files.readAllBytes(file))
                assertTrue(references.isEmpty(), "$file: $references")
            }
        }
    }

    // The VM supplies Lookup to these exact Java 17 compiler bootstraps. It isn't
    // available to the calling code. Still inspect every call-site type and argument.
    private val compilerBootstraps = listOf(
        java.lang.invoke.StringConcatFactory::class.java to setOf("makeConcat", "makeConcatWithConstants"),
        java.lang.invoke.LambdaMetafactory::class.java to setOf("metafactory", "altMetafactory"),
        java.lang.runtime.ObjectMethods::class.java to setOf("bootstrap")
    ).flatMap { (owner, names) ->
        owner.methods.filter { it.name in names }.map {
            Handle(H_INVOKESTATIC, Type.getInternalName(owner), it.name, Type.getMethodDescriptor(it), false)
        }
    }.toSet()

    private fun reflectionReferences(bytecode: ByteArray): Set<String> {
        val hits = mutableSetOf<String>()
        fun type(owner: String) {
            if (owner.startsWith("java/lang/reflect/") || owner.startsWith("kotlin/reflect/jvm/") ||
                owner.startsWith("kotlin/reflect/full/") || owner in setOf("java/lang/invoke/VarHandle", "sun/misc/Unsafe", "jdk/internal/misc/Unsafe") ||
                owner == "java/lang/invoke/MethodHandles" || owner.startsWith("java/lang/invoke/MethodHandles$")) hits += owner
        }
        fun descriptor(value: Type) {
            when (value.sort) {
                Type.METHOD -> { value.argumentTypes.forEach(::descriptor); descriptor(value.returnType) }
                Type.ARRAY -> descriptor(value.elementType)
                Type.OBJECT -> type(value.internalName)
            }
        }
        fun reference(owner: String, name: String, signature: String) {
            type(owner)
            descriptor(Type.getType(signature))
            if (owner == "java/lang/Class" && name in reflectiveClassMembers) hits += "$owner.$name"
        }
        fun handle(value: Handle) = reference(value.owner, value.name, value.desc)
        ClassReader(bytecode).accept(object : ClassVisitor(ASM9) {
            override fun visitField(access: Int, name: String, desc: String, signature: String?, value: Any?) =
                super.visitField(access, name, desc, signature, value).also { descriptor(Type.getType(desc)) }

            override fun visitMethod(access: Int, name: String, desc: String, signature: String?, exceptions: Array<out String>?): MethodVisitor {
                descriptor(Type.getMethodType(desc))
                return object : MethodVisitor(ASM9) {
                    override fun visitMethodInsn(opcode: Int, owner: String, name: String, desc: String, isInterface: Boolean) = reference(owner, name, desc)
                    override fun visitFieldInsn(opcode: Int, owner: String, name: String, descriptor: String) = reference(owner, name, descriptor)
                    override fun visitTypeInsn(opcode: Int, name: String) = type(name)
                    override fun visitLdcInsn(value: Any?) {
                        when (value) { is Type -> descriptor(value); is Handle -> handle(value) }
                    }
                    override fun visitInvokeDynamicInsn(name: String, descriptor: String, bootstrapMethodHandle: Handle, vararg bootstrapMethodArguments: Any) {
                        val callSite = Type.getMethodType(descriptor)
                        callSite.argumentTypes.forEach(::descriptor)
                        descriptor(callSite.returnType)
                        if (bootstrapMethodHandle !in compilerBootstraps) handle(bootstrapMethodHandle)
                        for (arg in bootstrapMethodArguments) visitLdcInsn(arg)
                    }
                }
            }
        }, ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
        return hits
    }

    @Test
    fun `compiler bootstrap cannot hide reflective arguments or call site types`() {
        val factory = compilerBootstraps.single { it.name == "metafactory" }
        fun fixture(site: String, target: Handle, bootstrap: Handle = factory) = ClassWriter(0).apply {
            visit(V17, ACC_PUBLIC, "fixtures/CallSite", null, "java/lang/Object", null)
            visitMethod(ACC_STATIC, "test", "()V", null, null).apply {
                visitCode()
                visitInvokeDynamicInsn("run", site, bootstrap, Type.getMethodType("()V"), target, Type.getMethodType("()V"))
                visitInsn(POP); visitInsn(RETURN); visitMaxs(1, 0); visitEnd()
            }
            visitEnd()
        }.toByteArray()
        val site = "()Ljava/lang/Runnable;"
        val ordinary = Handle(H_INVOKESTATIC, "fixtures/CallSite", "test", "()V", false)
        val lookup = "java/lang/invoke/MethodHandles\$Lookup"
        assertTrue(reflectionReferences(fixture(site, ordinary)).isEmpty())
        assertTrue(lookup in reflectionReferences(fixture("()L$lookup;", ordinary)))
        assertTrue(lookup in reflectionReferences(fixture(site, ordinary,
            Handle(H_INVOKESTATIC, "fixtures/Other", factory.name, factory.desc, false))))
        assertTrue("java/lang/Class.forName" in reflectionReferences(fixture(site,
            Handle(H_INVOKESTATIC, "java/lang/Class", "forName", "(Ljava/lang/String;)Ljava/lang/Class;", false))))
    }

    @Test
    fun `unrelated getter and ordinary strings are not Class method references`() {
        fun fixture(owner: String, method: String, signature: String): ByteArray = ClassWriter(0).apply {
            visit(V17, ACC_PUBLIC, "fixtures/test/NativeOwner", null, "java/lang/Object", null)
            visitMethod(ACC_PUBLIC or ACC_STATIC, "getFieldCount", "()V", null, null).apply {
                visitCode()
                visitLdcInsn("getDeclaredField")
                visitInsn(POP)
                visitInsn(ACONST_NULL)
                if (owner == "java/lang/Class") visitLdcInsn("member")
                visitMethodInsn(INVOKEVIRTUAL, owner, method, signature, false)
                visitInsn(POP)
                visitInsn(RETURN)
                visitMaxs(2, 0)
                visitEnd()
            }
            visitEnd()
        }.toByteArray()
        assertEquals(emptySet(), reflectionReferences(fixture("fixtures/Other", "getFieldCount", "()I")))
        assertTrue("java/lang/Class.getField" in reflectionReferences(fixture("java/lang/Class", "getField", "(Ljava/lang/String;)Ljava/lang/reflect/Field;")))
    }
}
