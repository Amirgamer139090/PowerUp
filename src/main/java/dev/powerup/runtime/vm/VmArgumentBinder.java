package dev.powerup.runtime.vm;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcModule;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class VmArgumentBinder {
    private final VmExecutionContext context;

    VmArgumentBinder(VmExecutionContext context) {
        this.context = context;
    }

    List<Value> bind(VmClosure closure, VmCallArguments arguments) {
        VmModuleView module = closure.moduleView();
        VmFunction function = module.function(closure.functionId());
        checkArgumentLimits(arguments);
        PbcModule.FunctionSignature signature = module.signature(closure.functionId());
        if (signature == null) {
            throw internalError("Function signature metadata is missing");
        }
        if (!signature.extended()) {
            return bindLegacy(function, arguments);
        }
        return bindExtended(module, function, closure, signature, arguments);
    }

    private List<Value> bindLegacy(VmFunction function, VmCallArguments arguments) {
        if (arguments.positional().size() != function.metadata().parameterCount()) {
            throw typeError("Function argument count does not match parameters");
        }
        if (!arguments.keywords().isEmpty()) {
            throw typeError("Legacy function does not accept keyword arguments");
        }
        return List.copyOf(arguments.positional());
    }

    private List<Value> bindExtended(VmModuleView module, VmFunction function, VmClosure closure,
                                     PbcModule.FunctionSignature signature, VmCallArguments arguments) {
        int declared = signature.declaredParameterCount();
        int positionalCount = signature.positionalParameterCount();
        if (declared < 0 || positionalCount < 0 || declared < positionalCount
                || declared > function.metadata().localSlots().size()
                || signature.parameterFlags().size() != declared) {
            throw internalError("Function signature metadata is inconsistent");
        }
        int variadicPositional = -1;
        int variadicKeyword = -1;
        for (int index = 0; index < declared; index++) {
            int flags = signature.parameterFlags().get(index);
            if ((flags & PbcModule.PARAM_VARIADIC_POSITIONAL) != 0) {
                variadicPositional = index;
            }
            if ((flags & PbcModule.PARAM_VARIADIC_KEYWORD) != 0) {
                variadicKeyword = index;
            }
        }
        int ordinaryPositional = variadicPositional >= 0 ? variadicPositional : positionalCount;
        if (arguments.positional().size() > ordinaryPositional && variadicPositional < 0) {
            throw typeError("Too many positional arguments");
        }
        Value[] bound = new Value[declared];
        boolean[] assigned = new boolean[declared];
        int fixedPositional = Math.min(arguments.positional().size(), ordinaryPositional);
        for (int index = 0; index < fixedPositional; index++) {
            bound[index] = arguments.positional().get(index);
            assigned[index] = true;
        }

        List<VmCallArguments.Keyword> unmatched = new ArrayList<>();
        Set<String> keywordNames = new HashSet<>();
        for (VmCallArguments.Keyword keyword : arguments.keywords()) {
            if (!keywordNames.add(keyword.name())) {
                throw typeError("Duplicate keyword argument: " + keyword.name());
            }
            int parameter = parameterNamed(module, function, keyword.name(), variadicKeyword, declared);
            int flags = parameter >= 0 ? signature.parameterFlags().get(parameter) : 0;
            boolean collect = parameter < 0 || parameter == variadicKeyword
                    || (flags & PbcModule.PARAM_VARIADIC_POSITIONAL) != 0
                    || (flags & PbcModule.PARAM_POSITIONAL_ONLY) != 0;
            if (collect) {
                if (variadicKeyword < 0) {
                    throw typeError("Unknown keyword argument: " + keyword.name());
                }
                unmatched.add(keyword);
                continue;
            }
            if (assigned[parameter]) {
                throw typeError("Duplicate value for parameter: " + keyword.name());
            }
            bound[parameter] = keyword.value();
            assigned[parameter] = true;
        }

        int defaultOrdinal = 0;
        for (int index = 0; index < declared; index++) {
            int flags = signature.parameterFlags().get(index);
            boolean hasDefault = (flags & PbcModule.PARAM_HAS_DEFAULT) != 0;
            if (index == variadicPositional || index == variadicKeyword) {
                if (hasDefault) {
                    throw internalError("Variadic parameter cannot have a default");
                }
                continue;
            }
            if (!assigned[index]) {
                if (!hasDefault) {
                    throw typeError("Missing required parameter: " + parameterName(module, function, index));
                }
                if (defaultOrdinal >= closure.defaults().size()) {
                    throw internalError("Closure default array does not match its signature");
                }
                bound[index] = closure.defaults().get(defaultOrdinal);
                assigned[index] = true;
            }
            if (hasDefault) {
                defaultOrdinal++;
            }
        }
        if (defaultOrdinal != closure.defaults().size()) {
            throw internalError("Closure default array does not match its signature");
        }

        if (variadicPositional >= 0) {
            int expandedCount = arguments.positional().size() - fixedPositional;
            if (expandedCount < 0 || expandedCount > context.accounting().maxCollectionElements()) {
                throw argumentLimit("Variadic positional argument limit exceeded");
            }
            Value[] expanded = arguments.positional().subList(fixedPositional, arguments.positional().size())
                    .toArray(Value[]::new);
            bound[variadicPositional] = context.runtime().list(expanded);
        }
        if (variadicKeyword >= 0) {
            if (unmatched.size() > context.accounting().maxCollectionElements()) {
                throw argumentLimit("Variadic keyword argument limit exceeded");
            }
            DictValue dictionary = context.runtime().dictionary();
            for (VmCallArguments.Keyword keyword : unmatched) {
                dictionary.put(context.runtime().string(keyword.name()), keyword.value());
            }
            bound[variadicKeyword] = dictionary;
        }
        for (Value value : bound) {
            if (value == null) {
                throw internalError("Parameter binding left an uninitialized value");
            }
        }
        return List.of(bound);
    }

    private int parameterNamed(VmModuleView module, VmFunction function, String name, int variadicKeyword,
                               int declared) {
        for (int index = 0; index < declared; index++) {
            if (index == variadicKeyword) {
                continue;
            }
            if (parameterName(module, function, index).equals(name)) {
                return index;
            }
        }
        return -1;
    }

    private String parameterName(VmModuleView module, VmFunction function, int index) {
        return module.name(function.metadata().localSlots().get(index).nameIndex());
    }

    private void checkArgumentLimits(VmCallArguments arguments) {
        long maximum = Math.min(context.profile().maxCallArguments(),
                context.profile().verificationProfile().limits().maxCallArguments());
        if (arguments.totalCount() > maximum || arguments.positional().size() > maximum
                || arguments.keywords().size() > maximum) {
            throw argumentLimit("Call argument count exceeds the execution limit");
        }
        if (arguments.positional().size() > context.accounting().maxCollectionElements()
                || arguments.keywords().size() > context.accounting().maxCollectionElements()) {
            throw argumentLimit("Expanded argument collection limit exceeded");
        }
    }

    private VmFailure typeError(String message) {
        return context.failure(VmExecutionStatus.FAILED, "TYPE_ERROR", message);
    }

    private VmFailure argumentLimit(String message) {
        return context.failure(VmExecutionStatus.FAILED, "ARGUMENT_LIMIT_EXCEEDED", message);
    }

    private VmFailure internalError(String message) {
        return context.failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR", message);
    }
}
