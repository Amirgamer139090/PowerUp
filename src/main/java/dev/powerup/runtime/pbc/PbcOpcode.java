package dev.powerup.runtime.pbc;

import java.util.HashMap;
import java.util.Map;

public enum PbcOpcode {
    LOAD_CONST(0x01, Operand.U32),
    LOAD_NONE(0x02, Operand.NONE),
    POP(0x03, Operand.NONE),
    DUP(0x04, Operand.NONE),
    ROT(0x05, Operand.U16),
    LOAD_LOCAL(0x10, Operand.U16),
    STORE_LOCAL(0x11, Operand.U16),
    LOAD_CELL(0x12, Operand.U16),
    STORE_CELL(0x13, Operand.U16),
    LOAD_FREE(0x14, Operand.U16),
    LOAD_GLOBAL(0x15, Operand.U16),
    STORE_GLOBAL(0x16, Operand.U16),
    LOAD_BUILTIN(0x17, Operand.U16),
    ADD(0x20, Operand.NONE),
    SUB(0x21, Operand.NONE),
    MUL(0x22, Operand.NONE),
    DIV(0x23, Operand.NONE),
    FLOOR_DIV(0x24, Operand.NONE),
    MOD(0x25, Operand.NONE),
    POW(0x26, Operand.NONE),
    NEGATE(0x27, Operand.NONE),
    COMPARE_EQ(0x28, Operand.NONE),
    COMPARE_NE(0x29, Operand.NONE),
    COMPARE_LT(0x2A, Operand.NONE),
    COMPARE_LE(0x2B, Operand.NONE),
    COMPARE_GT(0x2C, Operand.NONE),
    COMPARE_GE(0x2D, Operand.NONE),
    IS(0x2E, Operand.NONE),
    IS_NOT(0x2F, Operand.NONE),
    NOT(0x30, Operand.NONE),
    JUMP_IF_FALSE(0x31, Operand.I32),
    JUMP_IF_TRUE(0x32, Operand.I32),
    JUMP(0x33, Operand.I32),
    BUILD_LIST(0x40, Operand.U16),
    BUILD_DICT(0x41, Operand.U16),
    GET_ITEM(0x42, Operand.NONE),
    SET_ITEM(0x43, Operand.NONE),
    APPEND_LIST(0x44, Operand.NONE),
    REMOVE_ITEM(0x45, Operand.NONE),
    GET_SLICE(0x46, Operand.NONE),
    BUILD_SLICE(0x47, Operand.NONE),
    UNPACK_SEQUENCE(0x48, Operand.U32),
    GET_ITER(0x50, Operand.NONE),
    ITER_NEXT(0x51, Operand.NONE),
    FOR_ITER(0x52, Operand.I32),
    MAKE_FUNCTION(0x60, Operand.U16),
    CALL(0x61, Operand.U16),
    RETURN(0x62, Operand.NONE),
    CALL_V2(0x63, Operand.U32),
    BUILD_CLASS(0x64, Operand.U32),
    LOAD_CLASS(0x65, Operand.NONE),
    MAKE_METHOD(0x66, Operand.U32),
    STORE_CLASS_MEMBER(0x67, Operand.U32),
    LOAD_SUPER(0x68, Operand.NONE),
    LOAD_OBJECT_ATTR(0x69, Operand.U32),
    STORE_OBJECT_ATTR(0x6A, Operand.U32),
    SETUP_EXCEPT(0x70, Operand.U32),
    SETUP_FINALLY(0x71, Operand.U32),
    RAISE(0x72, Operand.NONE),
    END_FINALLY(0x73, Operand.NONE),
    IMPORT_MODULE(0x80, Operand.U16),
    LOAD_ATTR(0x81, Operand.U32),
    YIELD(0x90, Operand.NONE),
    HALT(0x91, Operand.NONE),
    YIELD_VALUE(0x92, Operand.NONE),
    AWAIT(0x93, Operand.NONE);

    private static final Map<Integer, PbcOpcode> BY_ID = new HashMap<>();

    static {
        for (PbcOpcode opcode : values()) {
            BY_ID.put(opcode.id, opcode);
        }
    }

    private final int id;
    private final Operand operand;

    PbcOpcode(int id, Operand operand) {
        this.id = id;
        this.operand = operand;
    }

    static PbcOpcode byId(int id) {
        return byId(id, PbcModule.FORMAT_V1);
    }

    public static PbcOpcode byId(int id, int formatVersion) {
        return byId(id, formatVersion, formatVersion);
    }

    public static PbcOpcode byId(int id, int formatVersion, int languageVersion) {
        PbcOpcode opcode = BY_ID.get(id);
        if (opcode == null) {
            return null;
        }
        boolean v2Only = opcode == CALL_V2 || opcode == YIELD_VALUE || opcode == AWAIT;
        boolean oop = opcode == BUILD_CLASS || opcode == LOAD_CLASS || opcode == MAKE_METHOD
                || opcode == STORE_CLASS_MEMBER || opcode == LOAD_SUPER || opcode == LOAD_OBJECT_ATTR
                || opcode == STORE_OBJECT_ATTR;
        if (v2Only && formatVersion != PbcModule.FORMAT_V2) {
            return null;
        }
        if (oop && (formatVersion != PbcModule.FORMAT_V2 || languageVersion != PbcModule.LANGUAGE_OOP)) {
            return null;
        }
        return opcode;
    }

    public boolean isOop() {
        return this == BUILD_CLASS || this == LOAD_CLASS || this == MAKE_METHOD
                || this == STORE_CLASS_MEMBER || this == LOAD_SUPER || this == LOAD_OBJECT_ATTR
                || this == STORE_OBJECT_ATTR;
    }

    public int id() {
        return id;
    }

    public int operandBytes() {
        return switch (operand) {
            case NONE -> 0;
            case U16 -> 2;
            case U32, I32 -> 4;
        };
    }

    boolean isSignedJump() {
        return operand == Operand.I32;
    }

    enum Operand {
        NONE,
        U16,
        U32,
        I32
    }
}
