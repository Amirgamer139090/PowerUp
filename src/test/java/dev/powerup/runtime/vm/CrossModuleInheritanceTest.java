package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcEncodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import org.junit.jupiter.api.Test;

class CrossModuleInheritanceTest {
    @Test
    void crossModuleInheritanceAndPolymorphicDispatch() {
        PbcModule baseModule = compile("class Animal:\n"
                + "    field name\n"
                + "    def __init__(self, name):\n"
                + "        self.name = name\n"
                + "    def speak(self):\n"
                + "        return \"generic\"\n"
                + "export Animal\n");
        PbcModule mainModule = compile("from base import Animal\n"
                + "class Dog(Animal):\n"
                + "    def speak(self):\n"
                + "        return \"woof\"\n"
                + "d = Dog(\"rex\")\n"
                + "result = d.speak()\n");

        MapModuleLoader loader = new MapModuleLoader().register("base", baseModule);
        VmExecutionResult result = execute(mainModule, loader);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals("woof", assertInstanceOf(dev.powerup.runtime.StringValue.class,
                result.globals().get("result")).value());
    }

    @Test
    void crossModuleSuperAndConstructorChaining() {
        PbcModule baseModule = compile("class Animal:\n"
                + "    field name\n"
                + "    def __init__(self, name):\n"
                + "        self.name = name\n"
                + "    def getName(self):\n"
                + "        return self.name\n"
                + "export Animal\n");
        PbcModule mainModule = compile("from base import Animal\n"
                + "class Dog(Animal):\n"
                + "    field breed\n"
                + "    def __init__(self, name, breed):\n"
                + "        super().__init__(name)\n"
                + "        self.breed = breed\n"
                + "    def getName(self):\n"
                + "        return super().getName()\n"
                + "d = Dog(\"rex\", \"shepherd\")\n"
                + "result = d.getName()\n");

        MapModuleLoader loader = new MapModuleLoader().register("base", baseModule);
        VmExecutionResult result = execute(mainModule, loader);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals("rex", assertInstanceOf(dev.powerup.runtime.StringValue.class,
                result.globals().get("result")).value());
    }

    @Test
    void multiLevelInheritanceAcrossModules() {
        PbcModule levelA = compile("class A:\n"
                + "    field val\n"
                + "    def __init__(self, val):\n"
                + "        self.val = val\n"
                + "    def get(self):\n"
                + "        return self.val\n"
                + "export A\n");
        PbcModule levelB = compile("from a import A\n"
                + "class B(A):\n"
                + "    def get(self):\n"
                + "        return super().get() + 1\n"
                + "export B\n");
        PbcModule mainModule = compile("from b import B\n"
                + "class C(B):\n"
                + "    def get(self):\n"
                + "        return super().get() + 1\n"
                + "c = C(10)\n"
                + "result = c.get()\n");

        MapModuleLoader loader = new MapModuleLoader()
                .register("a", levelA)
                .register("b", levelB);
        VmExecutionResult result = execute(mainModule, loader);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(12, intGlobal(result, "result"));
    }

    @Test
    void crossModulePropertiesAndVisibility() {
        PbcModule baseModule = compile("class Box:\n"
                + "    field value\n"
                + "    def __init__(self, value):\n"
                + "        self.value = value\n"
                + "    property def label(self):\n"
                + "        return self.value\n"
                + "export Box\n");
        PbcModule mainModule = compile("from base import Box\n"
                + "class ColoredBox(Box):\n"
                + "    property def label(self):\n"
                + "        return super().label\n"
                + "b = ColoredBox(5)\n"
                + "result = b.label\n");

        MapModuleLoader loader = new MapModuleLoader().register("base", baseModule);
        VmExecutionResult result = execute(mainModule, loader);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(5, intGlobal(result, "result"));
    }

    @Test
    void invalidBaseClassProducesGuestError() {
        PbcModule baseModule = compile("def notaclass():\n"
                + "    return 42\n"
                + "export notaclass\n");
        PbcModule mainModule = compile("from base import notaclass\n"
                + "class Bad(notaclass):\n"
                + "    pass\n");

        MapModuleLoader loader = new MapModuleLoader().register("base", baseModule);
        VmExecutionResult result = execute(mainModule, loader);
        assertFalse(result.isSuccess(), "Expected invalid base class to fail");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().contains("TYPE")
                || d.code().contains("RUNTIME")),
                "Expected type/runtime error, got: " + result.diagnostics());
    }

    @Test
    void crossModuleStaticMethodsAndBoundMethods() {
        PbcModule baseModule = compile("class Calculator:\n"
                + "    field value\n"
                + "    def __init__(self, value):\n"
                + "        self.value = value\n"
                + "    static def add(a, b):\n"
                + "        return a + b\n"
                + "    def getValue(self):\n"
                + "        return self.value\n"
                + "export Calculator\n");
        PbcModule mainModule = compile("from base import Calculator\n"
                + "class AdvancedCalculator(Calculator):\n"
                + "    def double(self):\n"
                + "        return self.getValue() * 2\n"
                + "c = AdvancedCalculator(21)\n"
                + "r1 = Calculator.add(3, 4)\n"
                + "r2 = c.double()\n"
                + "result = [r1, r2]\n");

        MapModuleLoader loader = new MapModuleLoader().register("base", baseModule);
        VmExecutionResult result = execute(mainModule, loader);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        dev.powerup.runtime.ListValue values = assertInstanceOf(dev.powerup.runtime.ListValue.class,
                result.globals().get("result"));
        assertEquals(7, intValue(values.get(0)));
        assertEquals(42, intValue(values.get(1)));
    }

    private static VmExecutionResult execute(PbcModule module, MapModuleLoader loader) {
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(module,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        VmExecutionResult result = slice.result().orElseThrow();
        session.release();
        return result;
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult result = Compiler.compile(parsed.program());
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        PbcModule module = result.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        PbcEncodingResult encoded = PbcCodec.encode(module);
        assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
        PbcDecodingResult decoded = PbcCodec.decode(encoded.bytesOrThrow());
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        return decoded.moduleOrThrow();
    }

    private static int intGlobal(VmExecutionResult result, String name) {
        return intValue(result.globals().get(name));
    }

    private static int intValue(dev.powerup.runtime.Value value) {
        return (int) assertInstanceOf(IntValue.class, value).value();
    }
}
