package com.sql.compiler.execution;

import org.bytedeco.javacpp.*;
import org.bytedeco.llvm.LLVM.*;
import static org.bytedeco.llvm.global.LLVM.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * 阶段5: LLVM JIT执行引擎
 * 
 * 对LLVM IR进行优化并通过JIT编译为机器码执行。
 * 
 * 优化管线（LLVM 17 New PassManager）：
 * 1. 使用 LLVMRunPasses + PassBuilder 进行优化
 * 2. JIT编译到本地机器码
 * 3. 执行并返回结果
 * 
 * 编译管线: [LLVM IR] → JITExecutionEngine → [机器码] → 执行结果
 */
public class JITExecutionEngine {

    private static final Logger log = LoggerFactory.getLogger(JITExecutionEngine.class);

    private LLVMExecutionEngineRef executionEngine;
    private LLVMModuleRef module;

    /**
     * 执行结果
     */
    public record ExecutionResult(
            long returnValue,
            double executionTimeMs,
            String irBeforeOpt,
            String irAfterOpt,
            boolean success,
            String errorMessage,
            OptimizationStats optimizationStats
    ) {
        /** 向后兼容的构造器 */
        public ExecutionResult(long returnValue, double executionTimeMs, String irBeforeOpt,
                               String irAfterOpt, boolean success, String errorMessage) {
            this(returnValue, executionTimeMs, irBeforeOpt, irAfterOpt, success, errorMessage, null);
        }

        @Override
        public String toString() {
            if (success) {
                return String.format("ExecutionResult{value=%d, time=%.2fms, opt=%s}",
                        returnValue, executionTimeMs, optimizationStats);
            } else {
                return String.format("ExecutionResult{error=%s}", errorMessage);
            }
        }
    }

    /**
     * 优化统计信息
     */
    public record OptimizationStats(
            int functionCount,
            int irSizeBefore,
            int irSizeAfter,
            double optimizationTimeMs,
            double jitCompileTimeMs
    ) {
        public double compressionRatio() {
            return irSizeBefore > 0 ? (1.0 - (double) irSizeAfter / irSizeBefore) * 100 : 0;
        }

        @Override
        public String toString() {
            return String.format("OptStats{funcs=%d, IR %d→%d chars (%.1f%% reduced), opt=%.2fms, jit=%.2fms}",
                    functionCount, irSizeBefore, irSizeAfter, compressionRatio(),
                    optimizationTimeMs, jitCompileTimeMs);
        }
    }

    public JITExecutionEngine() {
        // 确保LLVM已初始化
        LLVMInitializeNativeTarget();
        LLVMInitializeNativeAsmPrinter();
        LLVMInitializeNativeAsmParser();
    }

    /**
     * 编译优化并执行LLVM模块
     *
     * @param module        LLVM模块
     * @param functionName  要执行的函数名
     * @param args          函数参数
     * @return 执行结果
     */
    public ExecutionResult compileAndExecute(LLVMModuleRef module, String functionName, long... args) {
        log.info("========== 阶段5: LLVM编译优化与执行 ==========");
        this.module = module;

        // 保存优化前IR
        String irBefore = getModuleIR(module);
        log.info("优化前 LLVM IR:\n{}", irBefore);

        try {
            // 统计函数数量
            int funcCount = countFunctions(module);

            // Step 1: 运行优化Pass (使用LLVM 17 New PassManager)
            log.info("--- 运行LLVM优化Pass (New PassManager) ---");
            long optStart = System.nanoTime();
            runOptimizationPasses(module);
            double optTime = (System.nanoTime() - optStart) / 1_000_000.0;

            // 保存优化后IR
            String irAfter = getModuleIR(module);
            log.info("优化后 LLVM IR:\n{}", irAfter);

            OptimizationStats optStats = new OptimizationStats(
                    funcCount, irBefore.length(), irAfter.length(), optTime, 0);
            log.info("优化统计: {}", optStats);

            // Step 2: 创建JIT执行引擎
            log.info("--- 创建JIT执行引擎 ---");
            long jitStart = System.nanoTime();
            createJITEngine(module);
            double jitTime = (System.nanoTime() - jitStart) / 1_000_000.0;

            optStats = new OptimizationStats(
                    funcCount, irBefore.length(), irAfter.length(), optTime, jitTime);

            // Step 3: 查找并执行函数
            log.info("--- JIT编译并执行函数: {} ---", functionName);
            long startTime = System.nanoTime();

            LLVMValueRef function = LLVMGetNamedFunction(module, functionName);
            if (function == null || function.isNull()) {
                // 尝试查找第一个非声明函数
                function = LLVMGetFirstFunction(module);
                while (function != null && !function.isNull()) {
                    if (LLVMIsDeclaration(function) == 0) break;
                    function = LLVMGetNextFunction(function);
                }
                if (function == null || function.isNull()) {
                    return new ExecutionResult(0, 0, irBefore, irAfter, false,
                            "函数未找到: " + functionName);
                }
                functionName = LLVMGetValueName(function).getString();
                log.info("使用函数: {}", functionName);
            }

            // 确定函数参数数量
            int paramCount = LLVMCountParams(function);
            log.info("  函数参数数量: {}", paramCount);

            // 构建参数
            LLVMGenericValueRef[] llvmArgs;
            LongPointer mockData = null;

            if (paramCount > 0 && args.length == 0) {
                // 分配模拟行数据
                mockData = new LongPointer(64);
                mockData.put(0, 42);    // col offset=0: id=42
                mockData.put(1, 25);    // col offset=8: age=25
                mockData.put(2, 8000);  // col offset=16: salary=8000
                mockData.put(3, 100);   // col offset=24: misc=100
                mockData.put(4, 1);     // col offset=32: active=1(true)
                mockData.put(5, 0);     // col offset=40: name(ptr)
                mockData.put(6, 0);     // col offset=48: department(ptr)
                long dataAddr = mockData.address();
                log.info("  分配模拟行数据，地址: 0x{}", Long.toHexString(dataAddr));

                llvmArgs = new LLVMGenericValueRef[paramCount];
                llvmArgs[0] = LLVMCreateGenericValueOfInt(LLVMInt64Type(), dataAddr, 0);
                for (int i = 1; i < paramCount; i++) {
                    llvmArgs[i] = LLVMCreateGenericValueOfInt(LLVMInt64Type(), 0, 0);
                }
            } else {
                llvmArgs = new LLVMGenericValueRef[args.length];
                for (int i = 0; i < args.length; i++) {
                    llvmArgs[i] = LLVMCreateGenericValueOfInt(LLVMInt64Type(), args[i], 0);
                }
            }

            // 执行函数
            LLVMGenericValueRef result;
            if (llvmArgs.length == 0) {
                result = LLVMRunFunction(executionEngine, function,
                        0, (PointerPointer) null);
            } else {
                result = LLVMRunFunction(executionEngine, function,
                        llvmArgs.length, new PointerPointer<>(llvmArgs));
            }

            long endTime = System.nanoTime();
            double execTime = (endTime - startTime) / 1_000_000.0;

            long returnValue = LLVMGenericValueToInt(result, 0);

            log.info("✓ 执行完成!");
            log.info("  返回值: {}", returnValue);
            log.info("  执行时间: {}ms", String.format("%.2f", execTime));

            // 清理
            for (LLVMGenericValueRef arg : llvmArgs) {
                LLVMDisposeGenericValue(arg);
            }
            LLVMDisposeGenericValue(result);

            return new ExecutionResult(returnValue, execTime, irBefore, irAfter, true, null, optStats);

        } catch (Exception e) {
            log.error("执行失败", e);
            return new ExecutionResult(0, 0, irBefore, "", false, e.getMessage());
        }
    }

    /**
     * 统计模块中的函数数量（排除声明）
     */
    private int countFunctions(LLVMModuleRef module) {
        int count = 0;
        LLVMValueRef func = LLVMGetFirstFunction(module);
        while (func != null && !func.isNull()) {
            if (LLVMIsDeclaration(func) == 0) {
                count++;
            }
            func = LLVMGetNextFunction(func);
        }
        return count;
    }

    /**
     * 使用 LLVM 17 New PassManager 运行优化Pass
     * 
     * 通过 LLVMRunPasses API 使用文本格式的 pass pipeline 描述符
     * 等同于 -O2 优化级别的 pass 集合
     */
    private void runOptimizationPasses(LLVMModuleRef module) {
        // 获取目标三元组
        BytePointer triple = LLVMGetDefaultTargetTriple();
        BytePointer cpu = LLVMGetHostCPUName();
        BytePointer features = LLVMGetHostCPUFeatures();

        log.info("  目标: triple={}, cpu={}", triple.getString(), cpu.getString());

        // 创建 Target
        LLVMTargetRef target = new LLVMTargetRef();
        BytePointer error = new BytePointer((Pointer) null);
        if (LLVMGetTargetFromTriple(triple, target, error) != 0) {
            String errMsg = error.getString();
            LLVMDisposeMessage(error);
            log.warn("获取Target失败: {}, 跳过优化", errMsg);
            LLVMDisposeMessage(triple);
            LLVMDisposeMessage(cpu);
            LLVMDisposeMessage(features);
            return;
        }

        // 创建 TargetMachine (O2优化级别)
        LLVMTargetMachineRef targetMachine = LLVMCreateTargetMachine(
                target,
                triple,
                cpu,
                features,
                LLVMCodeGenLevelAggressive, // O3 优化级别
                LLVMRelocDefault,
                LLVMCodeModelJITDefault
        );

        // 创建 PassBuilder 选项
        LLVMPassBuilderOptionsRef passOptions = LLVMCreatePassBuilderOptions();
        LLVMPassBuilderOptionsSetLoopInterleaving(passOptions, 1);
        LLVMPassBuilderOptionsSetLoopVectorization(passOptions, 1);
        LLVMPassBuilderOptionsSetSLPVectorization(passOptions, 1);
        LLVMPassBuilderOptionsSetLoopUnrolling(passOptions, 1);
        LLVMPassBuilderOptionsSetMergeFunctions(passOptions, 1);

        // 使用保守的优化管线，避免修改函数签名
        // module(函数内联 + 全局DCE) + function(mem2reg + 指令合并 + GVN + 死代码消除 + CFG简化)
        String passes = "function(mem2reg,instcombine,reassociate,gvn,adce,simplifycfg)";
        log.info("  运行优化管线: {}", passes);

        LLVMErrorRef passError = LLVMRunPasses(module, passes, targetMachine, passOptions);
        if (passError != null && !passError.isNull()) {
            BytePointer errMsg = LLVMGetErrorMessage(passError);
            log.warn("优化Pass执行警告: {}", errMsg.getString());
            LLVMDisposeErrorMessage(errMsg);
        } else {
            log.info("  优化Pass执行成功 ✓");
        }

        // 清理
        LLVMDisposePassBuilderOptions(passOptions);
        LLVMDisposeTargetMachine(targetMachine);
        LLVMDisposeMessage(triple);
        LLVMDisposeMessage(cpu);
        LLVMDisposeMessage(features);
    }

    /**
     * 创建LLVM执行引擎（解释器模式，支持LLVMRunFunction完整参数传递）
     */
    private void createJITEngine(LLVMModuleRef module) {
        executionEngine = new LLVMExecutionEngineRef();
        BytePointer error = new BytePointer((Pointer) null);

        // 优先使用解释器（支持完整的 LLVMRunFunction 参数传递）
        if (LLVMCreateInterpreterForModule(executionEngine, module, error) != 0) {
            String errMsg = error.getString();
            LLVMDisposeMessage(error);

            // 回退到MCJIT
            log.warn("解释器创建失败: {}, 尝试MCJIT...", errMsg);
            LLVMMCJITCompilerOptions options = new LLVMMCJITCompilerOptions();
            LLVMInitializeMCJITCompilerOptions(options, options.sizeof());
            options.OptLevel(2);

            if (LLVMCreateMCJITCompilerForModule(executionEngine, module, options, options.sizeof(), error) != 0) {
                String errMsg2 = error.getString();
                LLVMDisposeMessage(error);
                throw new RuntimeException("执行引擎创建失败: " + errMsg2);
            }
            log.info("MCJIT引擎创建成功 ✓ (注意: 不支持完整参数传递)");
        } else {
            log.info("LLVM解释器创建成功 ✓ (支持完整参数传递)");
        }
    }

    /**
     * 获取模块的IR字符串
     */
    private String getModuleIR(LLVMModuleRef module) {
        BytePointer irStr = LLVMPrintModuleToString(module);
        String result = irStr.getString();
        LLVMDisposeMessage(irStr);
        return result;
    }

    /**
     * 列出模块中的所有函数
     */
    public List<String> listFunctions(LLVMModuleRef module) {
        List<String> functions = new ArrayList<>();
        LLVMValueRef func = LLVMGetFirstFunction(module);
        while (func != null && !func.isNull()) {
            if (LLVMIsDeclaration(func) == 0) {
                functions.add(LLVMGetValueName(func).getString());
            }
            func = LLVMGetNextFunction(func);
        }
        return functions;
    }

    /**
     * 释放资源
     */
    public void dispose() {
        if (executionEngine != null) LLVMDisposeExecutionEngine(executionEngine);
        log.info("JIT执行引擎资源已释放");
    }
}
