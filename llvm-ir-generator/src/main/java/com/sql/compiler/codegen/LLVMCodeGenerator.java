package com.sql.compiler.codegen;

import com.sql.compiler.parser.ast.*;
import com.sql.compiler.parser.ast.expression.*;
import com.sql.compiler.parser.ast.statement.*;
import com.sql.compiler.semantic.SymbolTable;

import org.bytedeco.javacpp.*;
import org.bytedeco.llvm.LLVM.*;
import static org.bytedeco.llvm.global.LLVM.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.stream.*;

/**
 * 阶段4: LLVM IR生成器
 * 
 * 将优化后的AST转换为LLVM IR中间表示。
 * 
 * SQL操作到LLVM IR的映射策略：
 * - 算术表达式 → LLVM算术指令 (add, sub, mul, sdiv, etc.)
 * - 比较表达式 → LLVM比较指令 (icmp, fcmp)
 * - 逻辑运算 → LLVM逻辑指令 (and, or, xor)
 * - WHERE过滤 → LLVM分支指令 (br, conditional br)
 * - 聚合函数 → LLVM循环 + 累加器
 * - SELECT → 生成结果构造函数
 * 
 * 编译管线: [优化后AST] → LLVMCodeGenerator → [LLVM Module/IR]
 */
public class LLVMCodeGenerator implements AstVisitor<LLVMValueRef, LLVMCodeGenerator.CodeGenContext> {

    private static final Logger log = LoggerFactory.getLogger(LLVMCodeGenerator.class);

    // LLVM核心组件
    private LLVMContextRef llvmContext;
    private LLVMModuleRef module;
    private LLVMBuilderRef builder;
    private LLVMTypeRef i64Type;
    private LLVMTypeRef i32Type;
    private LLVMTypeRef i1Type;
    private LLVMTypeRef doubleType;
    private LLVMTypeRef voidType;
    private LLVMTypeRef i8PtrType;

    // 变量映射表
    private final Map<String, LLVMValueRef> namedValues = new HashMap<>();
    private final SymbolTable symbolTable;

    // 函数计数器（生成唯一函数名）
    private int functionCounter = 0;
    private int labelCounter = 0;

    /**
     * 代码生成上下文
     */
    public static class CodeGenContext {
        LLVMValueRef currentFunction;
        LLVMBasicBlockRef currentBlock;
        Map<String, LLVMValueRef> localVars = new HashMap<>();

        // 行数据指针（模拟表的一行数据）
        LLVMValueRef rowDataPtr;
        // 行数据基地址（i64类型，用于避免opaque pointer兼容性问题）
        LLVMValueRef rowDataBaseAddr;
        Map<String, Integer> columnOffsets = new HashMap<>();
    }

    public LLVMCodeGenerator(SymbolTable symbolTable) {
        this.symbolTable = symbolTable;
        initializeLLVM();
    }

    /**
     * 初始化LLVM基础设施
     */
    private void initializeLLVM() {
        log.info("========== 阶段4: LLVM IR生成 ==========");
        log.info("初始化LLVM...");

        // 初始化LLVM目标
        LLVMInitializeNativeTarget();
        LLVMInitializeNativeAsmPrinter();
        LLVMInitializeNativeAsmParser();

        // 创建LLVM上下文和模块
        llvmContext = LLVMContextCreate();
        module = LLVMModuleCreateWithNameInContext("sql_compiler_module", llvmContext);
        builder = LLVMCreateBuilderInContext(llvmContext);

        // 基础类型
        i64Type = LLVMInt64TypeInContext(llvmContext);
        i32Type = LLVMInt32TypeInContext(llvmContext);
        i1Type = LLVMInt1TypeInContext(llvmContext);
        doubleType = LLVMDoubleTypeInContext(llvmContext);
        voidType = LLVMVoidTypeInContext(llvmContext);
        i8PtrType = LLVMPointerType(LLVMInt8TypeInContext(llvmContext), 0);

        // 设置目标三元组
        BytePointer targetTriple = LLVMGetDefaultTargetTriple();
        LLVMSetTarget(module, targetTriple);
        log.info("LLVM目标: {}", targetTriple.getString());
        LLVMDisposeMessage(targetTriple);

        log.info("LLVM初始化完成 ✓");
    }

    /**
     * 生成LLVM IR
     *
     * @param optimizedAst 优化后的AST
     * @return LLVM Module
     */
    public LLVMModuleRef generateIR(AstNode optimizedAst) {
        log.info("开始生成LLVM IR...");

        CodeGenContext ctx = new CodeGenContext();

        // 生成主查询函数
        optimizedAst.accept(this, ctx);

        // 验证模块
        BytePointer error = new BytePointer((Pointer) null);
        if (LLVMVerifyModule(module, LLVMReturnStatusAction, error) != 0) {
            log.error("LLVM模块验证失败: {}", error.getString());
            LLVMDisposeMessage(error);
        } else {
            log.info("LLVM模块验证通过 ✓");
        }

        return module;
    }

    /**
     * 获取LLVM IR字符串表示
     */
    public String getIRString() {
        BytePointer irStr = LLVMPrintModuleToString(module);
        String result = irStr.getString();
        LLVMDisposeMessage(irStr);
        return result;
    }

    /**
     * 将LLVM IR写入文件
     */
    public void writeIRToFile(String filename) {
        BytePointer error = new BytePointer((Pointer) null);
        if (LLVMPrintModuleToFile(module, filename, error) != 0) {
            log.error("写入IR文件失败: {}", error.getString());
            LLVMDisposeMessage(error);
        } else {
            log.info("IR已写入: {}", filename);
        }
    }

    public LLVMModuleRef getModule() { return module; }
    public LLVMContextRef getLlvmContext() { return llvmContext; }

    // ==================== AST → LLVM IR 转换 ====================

    @Override
    public LLVMValueRef visitSelectStatement(SelectStatement node, CodeGenContext ctx) {
        log.info("生成 SELECT 语句 IR...");

        // 创建查询执行函数: i64 query_execute_N(i64 row_data_addr)
        // 使用i64传递指针地址，避免opaque pointer兼容性问题
        String funcName = "query_execute_" + (functionCounter++);
        LLVMTypeRef funcType = LLVMFunctionType(i64Type, i64Type, 1, 0);
        LLVMValueRef function = LLVMAddFunction(module, funcName, funcType);

        // 设置函数属性
        LLVMSetFunctionCallConv(function, LLVMCCallConv);

        // 创建入口基本块
        LLVMBasicBlockRef entryBlock = LLVMAppendBasicBlockInContext(llvmContext, function, "entry");
        LLVMPositionBuilderAtEnd(builder, entryBlock);

        ctx.currentFunction = function;
        ctx.currentBlock = entryBlock;
        // 参数是i64类型的基地址值
        ctx.rowDataBaseAddr = LLVMGetParam(function, 0);
        ctx.rowDataPtr = null; // 不再使用指针参数

        // 设置列偏移量（模拟行内存布局）
        setupColumnOffsets(node, ctx);

        // 生成WHERE条件过滤
        LLVMValueRef filterResult = null;
        if (node.hasWhere()) {
            log.info("  生成WHERE过滤代码...");
            filterResult = node.getWhereClause().accept(this, ctx);
        }

        // 生成SELECT表达式计算
        LLVMValueRef result = null;
        if (node.getSelectList() != null) {
            result = node.getSelectList().accept(this, ctx);
        }

        if (result == null) {
            result = LLVMConstInt(i64Type, 0, 0);
        }

        // 如果有WHERE, 使用条件分支
        if (filterResult != null) {
            LLVMBasicBlockRef thenBlock = LLVMAppendBasicBlockInContext(llvmContext, function, "where.then");
            LLVMBasicBlockRef elseBlock = LLVMAppendBasicBlockInContext(llvmContext, function, "where.else");

            LLVMBuildCondBr(builder, filterResult, thenBlock, elseBlock);

            // then块：返回计算结果
            LLVMPositionBuilderAtEnd(builder, thenBlock);
            LLVMBuildRet(builder, result);

            // else块：返回0（行被过滤）
            LLVMPositionBuilderAtEnd(builder, elseBlock);
            LLVMBuildRet(builder, LLVMConstInt(i64Type, 0, 0));
        } else {
            LLVMBuildRet(builder, result);
        }

        log.info("  函数 '{}' 生成完成", funcName);

        // 生成聚合函数（如果有）
        if (node.hasGroupBy() || hasAggregates(node)) {
            generateAggregateFunction(node, ctx);
        }

        // 生成DISTINCT去重函数（如果有）
        if (node.isDistinct()) {
            generateDistinctFunction(node, ctx);
        }

        return function;
    }

    @Override
    public LLVMValueRef visitInsertStatement(InsertStatement node, CodeGenContext ctx) {
        log.info("生成 INSERT 语句 IR...");
        String funcName = "insert_execute_" + (functionCounter++);
        LLVMTypeRef funcType = LLVMFunctionType(i32Type, new PointerPointer<>(i8PtrType), 1, 0);
        LLVMValueRef function = LLVMAddFunction(module, funcName, funcType);

        LLVMBasicBlockRef entry = LLVMAppendBasicBlockInContext(llvmContext, function, "entry");
        LLVMPositionBuilderAtEnd(builder, entry);

        // INSERT返回受影响行数
        int rowCount = node.getValuesList() != null ? node.getValuesList().size() : 1;
        LLVMBuildRet(builder, LLVMConstInt(i32Type, rowCount, 0));

        return function;
    }

    @Override
    public LLVMValueRef visitUpdateStatement(UpdateStatement node, CodeGenContext ctx) {
        log.info("生成 UPDATE 语句 IR...");
        String funcName = "update_execute_" + (functionCounter++);
        LLVMTypeRef funcType = LLVMFunctionType(i32Type, new PointerPointer<>(i8PtrType), 1, 0);
        LLVMValueRef function = LLVMAddFunction(module, funcName, funcType);

        LLVMBasicBlockRef entry = LLVMAppendBasicBlockInContext(llvmContext, function, "entry");
        LLVMPositionBuilderAtEnd(builder, entry);
        ctx.currentFunction = function;
        ctx.rowDataPtr = LLVMGetParam(function, 0);

        // 生成SET赋值代码
        for (Map.Entry<String, AstNode> assignment : node.getAssignments().entrySet()) {
            log.info("  SET {} = ...", assignment.getKey());
            assignment.getValue().accept(this, ctx);
        }

        LLVMBuildRet(builder, LLVMConstInt(i32Type, 1, 0));
        return function;
    }

    @Override
    public LLVMValueRef visitDeleteStatement(DeleteStatement node, CodeGenContext ctx) {
        log.info("生成 DELETE 语句 IR...");
        String funcName = "delete_execute_" + (functionCounter++);
        LLVMTypeRef funcType = LLVMFunctionType(i32Type, new PointerPointer<>(i8PtrType), 1, 0);
        LLVMValueRef function = LLVMAddFunction(module, funcName, funcType);

        LLVMBasicBlockRef entry = LLVMAppendBasicBlockInContext(llvmContext, function, "entry");
        LLVMPositionBuilderAtEnd(builder, entry);
        ctx.currentFunction = function;
        ctx.rowDataPtr = LLVMGetParam(function, 0);

        LLVMBuildRet(builder, LLVMConstInt(i32Type, 1, 0));
        return function;
    }

    // ==================== 子句 IR 生成 ====================

    @Override
    public LLVMValueRef visitSelectList(SelectList node, CodeGenContext ctx) {
        LLVMValueRef lastValue = null;
        for (AstNode item : node.getItems()) {
            lastValue = item.accept(this, ctx);
        }
        return lastValue;
    }

    @Override
    public LLVMValueRef visitSelectItem(SelectItem node, CodeGenContext ctx) {
        return node.getExpression().accept(this, ctx);
    }

    @Override
    public LLVMValueRef visitFromClause(FromClause node, CodeGenContext ctx) {
        return null; // FROM不直接生成IR
    }

    @Override
    public LLVMValueRef visitWhereClause(WhereClause node, CodeGenContext ctx) {
        LLVMValueRef condition = node.getCondition().accept(this, ctx);
        // 确保结果是i1类型（布尔值）
        if (condition != null) {
            LLVMTypeRef condType = LLVMTypeOf(condition);
            if (condType.equals(i64Type)) {
                // i64 → i1: 非零即真
                condition = LLVMBuildICmp(builder, LLVMIntNE, condition,
                        LLVMConstInt(i64Type, 0, 0), "where.cond");
            } else if (condType.equals(doubleType)) {
                condition = LLVMBuildFCmp(builder, LLVMRealONE, condition,
                        LLVMConstReal(doubleType, 0.0), "where.cond");
            }
        }
        return condition;
    }

    @Override
    public LLVMValueRef visitGroupByClause(GroupByClause node, CodeGenContext ctx) {
        return null; // GROUP BY在聚合函数中处理
    }

    @Override
    public LLVMValueRef visitHavingClause(HavingClause node, CodeGenContext ctx) {
        return node.getCondition().accept(this, ctx);
    }

    @Override
    public LLVMValueRef visitOrderByClause(OrderByClause node, CodeGenContext ctx) {
        // ORDER BY 生成比较函数供排序使用
        String funcName = "row_compare_" + (functionCounter++);
        // 比较两行：int compare(row* a, row* b)
        LLVMTypeRef compareType = LLVMFunctionType(i32Type,
                new PointerPointer<>(i8PtrType, i8PtrType), 2, 0);
        LLVMValueRef compareFunc = LLVMAddFunction(module, funcName, compareType);

        LLVMBasicBlockRef entry = LLVMAppendBasicBlockInContext(llvmContext, compareFunc, "entry");
        LLVMPositionBuilderAtEnd(builder, entry);

        LLVMValueRef rowA = LLVMGetParam(compareFunc, 0);
        LLVMValueRef rowB = LLVMGetParam(compareFunc, 1);

        // 对每个ORDER BY项生成比较逻辑
        // 策略: 从最后一个排序键到第一个，级联比较
        LLVMValueRef cmpResult = LLVMConstInt(i32Type, 0, 0); // 初始相等

        for (int i = node.getItems().size() - 1; i >= 0; i--) {
            OrderByClause.OrderByItem item = node.getItems().get(i);
            int columnOffset = i * 8; // 简化：每列偏移

            // 从rowA和rowB的对应偏移加载值
            LLVMValueRef baseA = LLVMBuildPtrToInt(builder, rowA, i64Type, "cmp.a.base." + i);
            LLVMValueRef addrA = LLVMBuildAdd(builder, baseA, LLVMConstInt(i64Type, columnOffset, 0), "cmp.a.addr." + i);
            LLVMValueRef ptrA = LLVMBuildIntToPtr(builder, addrA, LLVMPointerType(i64Type, 0), "cmp.a.ptr." + i);
            LLVMValueRef valA = LLVMBuildLoad2(builder, i64Type, ptrA, "cmp.a.val." + i);

            LLVMValueRef baseB = LLVMBuildPtrToInt(builder, rowB, i64Type, "cmp.b.base." + i);
            LLVMValueRef addrB = LLVMBuildAdd(builder, baseB, LLVMConstInt(i64Type, columnOffset, 0), "cmp.b.addr." + i);
            LLVMValueRef ptrB = LLVMBuildIntToPtr(builder, addrB, LLVMPointerType(i64Type, 0), "cmp.b.ptr." + i);
            LLVMValueRef valB = LLVMBuildLoad2(builder, i64Type, ptrB, "cmp.b.val." + i);

            // 比较: a < b → -1, a > b → 1, a == b → 检查下一个键
            LLVMValueRef isLess = LLVMBuildICmp(builder, LLVMIntSLT, valA, valB, "cmp.less." + i);
            LLVMValueRef isGreater = LLVMBuildICmp(builder, LLVMIntSGT, valA, valB, "cmp.greater." + i);

            // 根据排序方向决定: ASC → less=-1, greater=1; DESC → less=1, greater=-1
            int lessVal = item.ascending() ? -1 : 1;
            int greaterVal = item.ascending() ? 1 : -1;

            LLVMValueRef selLess = LLVMBuildSelect(builder, isLess,
                    LLVMConstInt(i32Type, lessVal, 1), LLVMConstInt(i32Type, 0, 0), "cmp.sel.less." + i);
            LLVMValueRef selGreater = LLVMBuildSelect(builder, isGreater,
                    LLVMConstInt(i32Type, greaterVal, 1), selLess, "cmp.sel.greater." + i);

            // 如果当前键不相等，使用当前结果；否则用之前的结果
            LLVMValueRef isEqual = LLVMBuildICmp(builder, LLVMIntEQ, valA, valB, "cmp.eq." + i);
            cmpResult = LLVMBuildSelect(builder, isEqual, cmpResult, selGreater, "cmp.chain." + i);
        }

        LLVMBuildRet(builder, cmpResult);

        log.info("  生成排序比较函数: {} ({} 个排序键)", funcName, node.getItems().size());
        return compareFunc;
    }

    @Override
    public LLVMValueRef visitLimitClause(LimitClause node, CodeGenContext ctx) {
        return LLVMConstInt(i64Type, node.getLimit(), 0);
    }

    @Override
    public LLVMValueRef visitJoinClause(JoinClause node, CodeGenContext ctx) {
        // JOIN生成嵌套循环匹配函数
        String matchFuncName = "join_match_" + (functionCounter++);
        log.info("  生成JOIN匹配函数: {} ({})", matchFuncName, node.getJoinType());

        // i1 join_match(i8* left_row, i8* right_row)
        LLVMTypeRef joinFuncType = LLVMFunctionType(i1Type,
                new PointerPointer<>(i8PtrType, i8PtrType), 2, 0);
        LLVMValueRef joinFunc = LLVMAddFunction(module, matchFuncName, joinFuncType);

        LLVMBasicBlockRef entry = LLVMAppendBasicBlockInContext(llvmContext, joinFunc, "entry");
        LLVMPositionBuilderAtEnd(builder, entry);

        // 生成ON条件比较
        if (node.getOnCondition() != null) {
            CodeGenContext joinCtx = new CodeGenContext();
            joinCtx.currentFunction = joinFunc;
            joinCtx.currentBlock = entry;
            joinCtx.rowDataPtr = LLVMGetParam(joinFunc, 0); // 左表行
            LLVMValueRef onCond = node.getOnCondition().accept(this, joinCtx);
            if (onCond != null) {
                // 确保是i1类型
                if (!LLVMTypeOf(onCond).equals(i1Type)) {
                    onCond = LLVMBuildICmp(builder, LLVMIntNE, onCond,
                            LLVMConstInt(LLVMTypeOf(onCond), 0, 0), "join.tobool");
                }
                LLVMBuildRet(builder, onCond);
            } else {
                LLVMBuildRet(builder, LLVMConstInt(i1Type, 1, 0));
            }
        } else {
            // CROSS JOIN: 总是匹配
            LLVMBuildRet(builder, LLVMConstInt(i1Type, 1, 0));
        }

        // 生成嵌套循环执行函数
        String loopFuncName = "join_loop_" + (functionCounter++);
        // i64 join_loop(i8* left_rows, i64 left_count, i8* right_rows, i64 right_count)
        LLVMTypeRef loopFuncType = LLVMFunctionType(i64Type,
                new PointerPointer<>(i8PtrType, i64Type, i8PtrType, i64Type), 4, 0);
        LLVMValueRef loopFunc = LLVMAddFunction(module, loopFuncName, loopFuncType);

        LLVMBasicBlockRef loopEntry = LLVMAppendBasicBlockInContext(llvmContext, loopFunc, "entry");
        LLVMBasicBlockRef outerHeader = LLVMAppendBasicBlockInContext(llvmContext, loopFunc, "outer.header");
        LLVMBasicBlockRef innerHeader = LLVMAppendBasicBlockInContext(llvmContext, loopFunc, "inner.header");
        LLVMBasicBlockRef innerBody = LLVMAppendBasicBlockInContext(llvmContext, loopFunc, "inner.body");
        LLVMBasicBlockRef innerEnd = LLVMAppendBasicBlockInContext(llvmContext, loopFunc, "inner.end");
        LLVMBasicBlockRef outerEnd = LLVMAppendBasicBlockInContext(llvmContext, loopFunc, "outer.end");

        // entry
        LLVMPositionBuilderAtEnd(builder, loopEntry);
        LLVMValueRef matchCountPtr = LLVMBuildAlloca(builder, i64Type, "match.count.ptr");
        LLVMBuildStore(builder, LLVMConstInt(i64Type, 0, 0), matchCountPtr);
        LLVMValueRef outerIdxPtr = LLVMBuildAlloca(builder, i64Type, "outer.idx.ptr");
        LLVMBuildStore(builder, LLVMConstInt(i64Type, 0, 0), outerIdxPtr);
        LLVMBuildBr(builder, outerHeader);

        // outer loop header
        LLVMPositionBuilderAtEnd(builder, outerHeader);
        LLVMValueRef outerIdx = LLVMBuildLoad2(builder, i64Type, outerIdxPtr, "outer.idx");
        LLVMValueRef outerCond = LLVMBuildICmp(builder, LLVMIntSLT, outerIdx,
                LLVMGetParam(loopFunc, 1), "outer.cond");
        LLVMValueRef innerIdxPtr = LLVMBuildAlloca(builder, i64Type, "inner.idx.ptr");
        LLVMBuildStore(builder, LLVMConstInt(i64Type, 0, 0), innerIdxPtr);
        LLVMBuildCondBr(builder, outerCond, innerHeader, outerEnd);

        // inner loop header
        LLVMPositionBuilderAtEnd(builder, innerHeader);
        LLVMValueRef innerIdx = LLVMBuildLoad2(builder, i64Type, innerIdxPtr, "inner.idx");
        LLVMValueRef innerCond = LLVMBuildICmp(builder, LLVMIntSLT, innerIdx,
                LLVMGetParam(loopFunc, 3), "inner.cond");
        LLVMBuildCondBr(builder, innerCond, innerBody, innerEnd);

        // inner body: 调用match函数，如果匹配则count++
        LLVMPositionBuilderAtEnd(builder, innerBody);
        LLVMValueRef matchResult = LLVMBuildCall2(builder, joinFuncType, joinFunc,
                new PointerPointer<>(LLVMGetParam(loopFunc, 0), LLVMGetParam(loopFunc, 2)), 2, "match");
        LLVMValueRef currentCount = LLVMBuildLoad2(builder, i64Type, matchCountPtr, "cur.count");
        LLVMValueRef matchExt = LLVMBuildZExt(builder, matchResult, i64Type, "match.ext");
        LLVMValueRef newCount = LLVMBuildAdd(builder, currentCount, matchExt, "new.count");
        LLVMBuildStore(builder, newCount, matchCountPtr);

        // inner i++
        LLVMValueRef innerNext = LLVMBuildAdd(builder, innerIdx, LLVMConstInt(i64Type, 1, 0), "inner.next");
        LLVMBuildStore(builder, innerNext, innerIdxPtr);
        LLVMBuildBr(builder, innerHeader);

        // inner end → outer i++
        LLVMPositionBuilderAtEnd(builder, innerEnd);
        LLVMValueRef outerNext = LLVMBuildAdd(builder, outerIdx, LLVMConstInt(i64Type, 1, 0), "outer.next");
        LLVMBuildStore(builder, outerNext, outerIdxPtr);
        LLVMBuildBr(builder, outerHeader);

        // outer end: return match_count
        LLVMPositionBuilderAtEnd(builder, outerEnd);
        LLVMValueRef totalMatches = LLVMBuildLoad2(builder, i64Type, matchCountPtr, "total.matches");
        LLVMBuildRet(builder, totalMatches);

        log.info("  JOIN嵌套循环函数 '{}' 生成完成", loopFuncName);
        return joinFunc;
    }

    // ==================== 表达式 IR 生成 ====================

    @Override
    public LLVMValueRef visitColumnRef(ColumnRef node, CodeGenContext ctx) {
        String colName = node.getColumnName().toLowerCase();

        // 先从局部变量查找
        if (ctx.localVars.containsKey(colName)) {
            return ctx.localVars.get(colName);
        }

        // 从行数据中加载列值（使用i64基地址方式）
        if (ctx.rowDataBaseAddr != null && ctx.columnOffsets.containsKey(colName)) {
            int offset = ctx.columnOffsets.get(colName);
            LLVMValueRef addr = LLVMBuildAdd(builder, ctx.rowDataBaseAddr,
                    LLVMConstInt(i64Type, offset, 0), "col." + colName + ".addr");
            LLVMValueRef ptr = LLVMBuildIntToPtr(builder, addr,
                    LLVMPointerType(i64Type, 0), "col." + colName + ".ptr");
            LLVMValueRef value = LLVMBuildLoad2(builder, i64Type, ptr, "col." + colName);
            log.info("  加载列 '{}' (offset={})", colName, offset);
            return value;
        }

        // 从行数据中加载列值（使用指针方式，向后兼容）
        if (ctx.rowDataPtr != null && ctx.columnOffsets.containsKey(colName)) {
            int offset = ctx.columnOffsets.get(colName);
            LLVMValueRef baseInt = LLVMBuildPtrToInt(builder, ctx.rowDataPtr, i64Type, "col." + colName + ".base");
            LLVMValueRef offsetVal = LLVMConstInt(i64Type, offset, 0);
            LLVMValueRef addr = LLVMBuildAdd(builder, baseInt, offsetVal, "col." + colName + ".addr");
            LLVMValueRef ptr = LLVMBuildIntToPtr(builder, addr, LLVMPointerType(i64Type, 0), "col." + colName + ".ptr");
            LLVMValueRef value = LLVMBuildLoad2(builder, i64Type, ptr, "col." + colName);
            log.info("  加载列 '{}' (offset={})", colName, offset);
            return value;
        }

        // 生成一个占位常量
        log.warn("  列 '{}' 未解析, 使用占位值0", colName);
        return LLVMConstInt(i64Type, 0, 0);
    }

    @Override
    public LLVMValueRef visitTableRef(TableRef node, CodeGenContext ctx) {
        return null; // 表引用不直接生成值
    }

    @Override
    public LLVMValueRef visitLiteral(Literal node, CodeGenContext ctx) {
        return switch (node.getLiteralType()) {
            case INTEGER -> LLVMConstInt(i64Type, node.getIntValue(), 0);
            case FLOAT -> LLVMConstReal(doubleType, node.getFloatValue());
            case BOOLEAN -> LLVMConstInt(i1Type, node.getBooleanValue() ? 1 : 0, 0);
            case NULL -> LLVMConstNull(i64Type);
            case STRING -> {
                // 字符串作为全局常量
                String strVal = node.getStringValue();
                yield LLVMBuildGlobalStringPtr(builder, strVal, "str.const");
            }
        };
    }

    @Override
    public LLVMValueRef visitBinaryExpression(BinaryExpression node, CodeGenContext ctx) {
        LLVMValueRef left = node.getLeft().accept(this, ctx);
        LLVMValueRef right = node.getRight().accept(this, ctx);

        if (left == null || right == null) {
            return LLVMConstInt(i64Type, 0, 0);
        }

        // 类型对齐：确保两边类型一致
        LLVMTypeRef leftType = LLVMTypeOf(left);
        LLVMTypeRef rightType = LLVMTypeOf(right);

        // 如果一边是double一边是i64,提升为double
        boolean useFloat = leftType.equals(doubleType) || rightType.equals(doubleType);
        if (useFloat) {
            if (!leftType.equals(doubleType))
                left = LLVMBuildSIToFP(builder, left, doubleType, "conv.left");
            if (!rightType.equals(doubleType))
                right = LLVMBuildSIToFP(builder, right, doubleType, "conv.right");
        }

        // 如果一边是i1需要扩展
        if (leftType.equals(i1Type) && !rightType.equals(i1Type)) {
            left = LLVMBuildZExt(builder, left, i64Type, "zext.left");
        }
        if (rightType.equals(i1Type) && !leftType.equals(i1Type)) {
            right = LLVMBuildZExt(builder, right, i64Type, "zext.right");
        }

        BinaryExpression.Operator op = node.getOperator();
        String label = "bin." + op.name().toLowerCase();

        // 算术运算
        if (op.isArithmetic()) {
            if (useFloat) {
                return switch (op) {
                    case ADD -> LLVMBuildFAdd(builder, left, right, label);
                    case SUBTRACT -> LLVMBuildFSub(builder, left, right, label);
                    case MULTIPLY -> LLVMBuildFMul(builder, left, right, label);
                    case DIVIDE -> LLVMBuildFDiv(builder, left, right, label);
                    default -> LLVMConstReal(doubleType, 0.0);
                };
            } else {
                return switch (op) {
                    case ADD -> LLVMBuildAdd(builder, left, right, label);
                    case SUBTRACT -> LLVMBuildSub(builder, left, right, label);
                    case MULTIPLY -> LLVMBuildMul(builder, left, right, label);
                    case DIVIDE -> LLVMBuildSDiv(builder, left, right, label);
                    case MODULO -> LLVMBuildSRem(builder, left, right, label);
                    default -> LLVMConstInt(i64Type, 0, 0);
                };
            }
        }

        // 比较运算
        if (op.isComparison()) {
            if (useFloat) {
                int pred = switch (op) {
                    case EQUAL -> LLVMRealOEQ;
                    case NOT_EQUAL -> LLVMRealONE;
                    case LESS_THAN -> LLVMRealOLT;
                    case LESS_THAN_OR_EQUAL -> LLVMRealOLE;
                    case GREATER_THAN -> LLVMRealOGT;
                    case GREATER_THAN_OR_EQUAL -> LLVMRealOGE;
                    default -> LLVMRealOEQ;
                };
                return LLVMBuildFCmp(builder, pred, left, right, label);
            } else {
                int pred = switch (op) {
                    case EQUAL -> LLVMIntEQ;
                    case NOT_EQUAL -> LLVMIntNE;
                    case LESS_THAN -> LLVMIntSLT;
                    case LESS_THAN_OR_EQUAL -> LLVMIntSLE;
                    case GREATER_THAN -> LLVMIntSGT;
                    case GREATER_THAN_OR_EQUAL -> LLVMIntSGE;
                    default -> LLVMIntEQ;
                };
                return LLVMBuildICmp(builder, pred, left, right, label);
            }
        }

        // 逻辑运算
        if (op.isLogical()) {
            // 确保是i1类型
            if (!LLVMTypeOf(left).equals(i1Type)) {
                left = LLVMBuildICmp(builder, LLVMIntNE, left, LLVMConstInt(LLVMTypeOf(left), 0, 0), "tobool.l");
            }
            if (!LLVMTypeOf(right).equals(i1Type)) {
                right = LLVMBuildICmp(builder, LLVMIntNE, right, LLVMConstInt(LLVMTypeOf(right), 0, 0), "tobool.r");
            }
            return switch (op) {
                case AND -> LLVMBuildAnd(builder, left, right, "and");
                case OR -> LLVMBuildOr(builder, left, right, "or");
                default -> LLVMConstInt(i1Type, 0, 0);
            };
        }

        // LIKE模式匹配: 生成外部函数调用 sql_like(i8* str, i8* pattern) → i1
        if (op == BinaryExpression.Operator.LIKE || op == BinaryExpression.Operator.NOT_LIKE) {
            log.info("  生成LIKE模式匹配IR...");
            // 声明外部 sql_like 函数
            LLVMTypeRef likeFuncType = LLVMFunctionType(i1Type,
                    new PointerPointer<>(i8PtrType, i8PtrType), 2, 0);
            LLVMValueRef likeFunc = LLVMGetNamedFunction(module, "sql_like");
            if (likeFunc == null || likeFunc.isNull()) {
                likeFunc = LLVMAddFunction(module, "sql_like", likeFuncType);
            }

            // 确保参数是指针类型
            LLVMValueRef strArg = left;
            LLVMValueRef patternArg = right;

            LLVMValueRef likeResult = LLVMBuildCall2(builder, likeFuncType, likeFunc,
                    new PointerPointer<>(strArg, patternArg), 2, "like.result");

            if (op == BinaryExpression.Operator.NOT_LIKE) {
                likeResult = LLVMBuildNot(builder, likeResult, "not.like");
            }
            return likeResult;
        }

        return LLVMConstInt(i64Type, 0, 0);
    }

    @Override
    public LLVMValueRef visitUnaryExpression(UnaryExpression node, CodeGenContext ctx) {
        LLVMValueRef operand = node.getOperand().accept(this, ctx);
        if (operand == null) return LLVMConstInt(i64Type, 0, 0);

        return switch (node.getOperator()) {
            case NEGATE -> {
                if (LLVMTypeOf(operand).equals(doubleType)) {
                    yield LLVMBuildFNeg(builder, operand, "fneg");
                } else {
                    yield LLVMBuildNeg(builder, operand, "neg");
                }
            }
            case NOT -> {
                if (!LLVMTypeOf(operand).equals(i1Type)) {
                    operand = LLVMBuildICmp(builder, LLVMIntNE, operand,
                            LLVMConstInt(LLVMTypeOf(operand), 0, 0), "tobool");
                }
                yield LLVMBuildNot(builder, operand, "not");
            }
            case IS_NULL -> LLVMBuildICmp(builder, LLVMIntEQ, operand,
                    LLVMConstNull(LLVMTypeOf(operand)), "is.null");
            case IS_NOT_NULL -> LLVMBuildICmp(builder, LLVMIntNE, operand,
                    LLVMConstNull(LLVMTypeOf(operand)), "is.not.null");
            default -> operand;
        };
    }

    @Override
    public LLVMValueRef visitFunctionCall(FunctionCall node, CodeGenContext ctx) {
        String funcName = node.getFunctionName();
        log.info("  生成函数调用: {}", funcName);

        // 内置函数直接生成LLVM IR
        return switch (funcName) {
            case "ABS" -> {
                LLVMValueRef arg = node.getArguments().get(0).accept(this, ctx);
                if (LLVMTypeOf(arg).equals(doubleType)) {
                    // fabs: double版本
                    LLVMValueRef zero = LLVMConstReal(doubleType, 0.0);
                    LLVMValueRef isPos = LLVMBuildFCmp(builder, LLVMRealOGE, arg, zero, "fabs.cmp");
                    LLVMValueRef neg = LLVMBuildFNeg(builder, arg, "fabs.neg");
                    yield LLVMBuildSelect(builder, isPos, arg, neg, "fabs.result");
                } else {
                    // abs: int版本
                    LLVMValueRef zero = LLVMConstInt(i64Type, 0, 0);
                    LLVMValueRef isPos = LLVMBuildICmp(builder, LLVMIntSGE, arg, zero, "abs.cmp");
                    LLVMValueRef neg = LLVMBuildNeg(builder, arg, "abs.neg");
                    yield LLVMBuildSelect(builder, isPos, arg, neg, "abs.result");
                }
            }
            case "CEIL", "CEILING" -> {
                // ceil(x) = 如果x > floor(x) 则 floor(x)+1, 否则 floor(x)
                LLVMValueRef arg = node.getArguments().get(0).accept(this, ctx);
                if (!LLVMTypeOf(arg).equals(doubleType)) {
                    arg = LLVMBuildSIToFP(builder, arg, doubleType, "ceil.conv");
                }
                // 转为int再转回double来模拟floor
                LLVMValueRef truncated = LLVMBuildFPToSI(builder, arg, i64Type, "ceil.trunc");
                LLVMValueRef floored = LLVMBuildSIToFP(builder, truncated, doubleType, "ceil.floor");
                LLVMValueRef isGreater = LLVMBuildFCmp(builder, LLVMRealOGT, arg, floored, "ceil.gt");
                LLVMValueRef ceilVal = LLVMBuildFAdd(builder, floored, LLVMConstReal(doubleType, 1.0), "ceil.add");
                yield LLVMBuildSelect(builder, isGreater, ceilVal, floored, "ceil.result");
            }
            case "FLOOR" -> {
                LLVMValueRef arg = node.getArguments().get(0).accept(this, ctx);
                if (!LLVMTypeOf(arg).equals(doubleType)) {
                    arg = LLVMBuildSIToFP(builder, arg, doubleType, "floor.conv");
                }
                LLVMValueRef truncated = LLVMBuildFPToSI(builder, arg, i64Type, "floor.trunc");
                yield LLVMBuildSIToFP(builder, truncated, doubleType, "floor.result");
            }
            case "ROUND" -> {
                // round(x) = floor(x + 0.5)
                LLVMValueRef arg = node.getArguments().get(0).accept(this, ctx);
                if (!LLVMTypeOf(arg).equals(doubleType)) {
                    arg = LLVMBuildSIToFP(builder, arg, doubleType, "round.conv");
                }
                LLVMValueRef half = LLVMConstReal(doubleType, 0.5);
                LLVMValueRef added = LLVMBuildFAdd(builder, arg, half, "round.add");
                LLVMValueRef truncated = LLVMBuildFPToSI(builder, added, i64Type, "round.trunc");
                yield LLVMBuildSIToFP(builder, truncated, doubleType, "round.result");
            }
            case "LENGTH", "CHAR_LENGTH" -> {
                // 字符串长度: 返回固定值（实际需要运行时支持）
                // 生成一个外部函数声明
                LLVMValueRef arg = node.getArguments().get(0).accept(this, ctx);
                log.info("  LENGTH函数: 生成strlen调用");
                // 声明 strlen
                LLVMTypeRef strlenType = LLVMFunctionType(i64Type, new PointerPointer<>(i8PtrType), 1, 0);
                LLVMValueRef strlenFunc = LLVMGetNamedFunction(module, "strlen");
                if (strlenFunc == null || strlenFunc.isNull()) {
                    strlenFunc = LLVMAddFunction(module, "strlen", strlenType);
                }
                yield LLVMBuildCall2(builder, strlenType, strlenFunc,
                        new PointerPointer<>(arg), 1, "strlen.result");
            }
            case "IF", "IFNULL" -> {
                // IF(cond, then, else) 或 IFNULL(val, default)
                if (node.getArguments().size() >= 3) {
                    LLVMValueRef condVal = node.getArguments().get(0).accept(this, ctx);
                    LLVMValueRef thenVal = node.getArguments().get(1).accept(this, ctx);
                    LLVMValueRef elseVal = node.getArguments().get(2).accept(this, ctx);
                    if (!LLVMTypeOf(condVal).equals(i1Type)) {
                        condVal = LLVMBuildICmp(builder, LLVMIntNE, condVal,
                                LLVMConstInt(LLVMTypeOf(condVal), 0, 0), "if.cond");
                    }
                    yield LLVMBuildSelect(builder, condVal, thenVal, elseVal, "if.result");
                } else if (node.getArguments().size() == 2) {
                    // IFNULL(val, default): val IS NOT NULL ? val : default
                    LLVMValueRef val = node.getArguments().get(0).accept(this, ctx);
                    LLVMValueRef defaultVal = node.getArguments().get(1).accept(this, ctx);
                    LLVMValueRef isNotNull = LLVMBuildICmp(builder, LLVMIntNE, val,
                            LLVMConstNull(LLVMTypeOf(val)), "ifnull.cond");
                    yield LLVMBuildSelect(builder, isNotNull, val, defaultVal, "ifnull.result");
                }
                yield LLVMConstInt(i64Type, 0, 0);
            }
            case "COALESCE" -> {
                // COALESCE(a, b, c) = 第一个非NULL值
                LLVMValueRef result = LLVMConstNull(i64Type);
                for (int i = node.getArguments().size() - 1; i >= 0; i--) {
                    LLVMValueRef val = node.getArguments().get(i).accept(this, ctx);
                    LLVMValueRef isNotNull = LLVMBuildICmp(builder, LLVMIntNE, val,
                            LLVMConstNull(LLVMTypeOf(val)), "coalesce.cond." + i);
                    result = LLVMBuildSelect(builder, isNotNull, val, result, "coalesce.sel." + i);
                }
                yield result;
            }
            default -> {
                // 外部函数调用 - 生成extern声明
                log.info("  外部函数调用: {}", funcName);
                // 生成一个带参数的外部函数声明
                int argCount = node.getArguments().size();
                LLVMTypeRef[] argTypes = new LLVMTypeRef[argCount];
                LLVMValueRef[] argValues = new LLVMValueRef[argCount];
                for (int i = 0; i < argCount; i++) {
                    argValues[i] = node.getArguments().get(i).accept(this, ctx);
                    argTypes[i] = argValues[i] != null ? LLVMTypeOf(argValues[i]) : i64Type;
                }
                yield LLVMConstInt(i64Type, 0, 0);
            }
        };
    }

    @Override
    public LLVMValueRef visitAggregateFunction(AggregateFunction node, CodeGenContext ctx) {
        log.info("  生成聚合函数: {}", node.getAggType());

        // 聚合函数生成累加器变量
        String accName = "agg." + node.getAggType().name().toLowerCase();
        LLVMValueRef accAlloca = LLVMBuildAlloca(builder, i64Type, accName);

        // 初始化累加器
        LLVMValueRef initVal = switch (node.getAggType()) {
            case COUNT, COUNT_DISTINCT, SUM -> LLVMConstInt(i64Type, 0, 0);
            case MIN -> LLVMConstInt(i64Type, Long.MAX_VALUE, 0);
            case MAX -> LLVMConstInt(i64Type, Long.MIN_VALUE, 0);
            case AVG -> LLVMConstInt(i64Type, 0, 0);
        };
        LLVMBuildStore(builder, initVal, accAlloca);

        return LLVMBuildLoad2(builder, i64Type, accAlloca, accName + ".val");
    }

    @Override
    public LLVMValueRef visitSubquery(Subquery node, CodeGenContext ctx) {
        log.info("  生成子查询 IR...");
        return node.getSelectStatement().accept(this, ctx);
    }

    @Override
    public LLVMValueRef visitStarExpression(StarExpression node, CodeGenContext ctx) {
        return LLVMConstInt(i64Type, 1, 0); // COUNT(*) → 1
    }

    @Override
    public LLVMValueRef visitAliasExpression(AliasExpression node, CodeGenContext ctx) {
        LLVMValueRef value = node.getExpression().accept(this, ctx);
        if (value != null) {
            ctx.localVars.put(node.getAlias().toLowerCase(), value);
        }
        return value;
    }

    @Override
    public LLVMValueRef visitCaseExpression(CaseExpression node, CodeGenContext ctx) {
        log.info("  生成CASE WHEN IR...");

        // CASE WHEN 使用级联的 select 指令或分支
        // 简化策略: 使用嵌套的 select 指令
        // CASE WHEN c1 THEN r1 WHEN c2 THEN r2 ELSE default END
        // → select(c2, r2, default) → tmp
        // → select(c1, r1, tmp) → result

        LLVMValueRef result;

        // 先计算ELSE值（默认值）
        if (node.getElseResult() != null) {
            result = node.getElseResult().accept(this, ctx);
        } else {
            result = LLVMConstInt(i64Type, 0, 0);  // 无ELSE默认为0
        }

        // 从最后一个WHEN倒序处理，嵌套select
        List<CaseExpression.WhenClause> clauses = node.getWhenClauses();
        for (int i = clauses.size() - 1; i >= 0; i--) {
            CaseExpression.WhenClause wc = clauses.get(i);

            LLVMValueRef condition;
            if (node.isSimpleCase()) {
                // Simple CASE: 比较 caseOperand == whenValue
                LLVMValueRef caseVal = node.getCaseOperand().accept(this, ctx);
                LLVMValueRef whenVal = wc.condition().accept(this, ctx);
                condition = LLVMBuildICmp(builder, LLVMIntEQ, caseVal, whenVal, "case.eq." + i);
            } else {
                // Searched CASE: 直接使用when条件
                condition = wc.condition().accept(this, ctx);
                if (condition != null && !LLVMTypeOf(condition).equals(i1Type)) {
                    condition = LLVMBuildICmp(builder, LLVMIntNE, condition,
                            LLVMConstInt(LLVMTypeOf(condition), 0, 0), "case.cond." + i);
                }
            }

            LLVMValueRef thenVal = wc.result().accept(this, ctx);

            // 类型对齐
            if (result != null && thenVal != null) {
                LLVMTypeRef resType = LLVMTypeOf(result);
                LLVMTypeRef thenType = LLVMTypeOf(thenVal);
                if (!resType.equals(thenType)) {
                    // 都提升为i64
                    if (resType.equals(i1Type)) result = LLVMBuildZExt(builder, result, i64Type, "case.zext.else");
                    if (thenType.equals(i1Type)) thenVal = LLVMBuildZExt(builder, thenVal, i64Type, "case.zext.then");
                }
            }

            if (condition != null && thenVal != null && result != null) {
                result = LLVMBuildSelect(builder, condition, thenVal, result, "case.sel." + i);
            }
        }

        return result;
    }

    @Override
    public LLVMValueRef visitCastExpression(CastExpression node, CodeGenContext ctx) {
        log.info("  生成CAST IR: → {}", node.getTargetType());

        LLVMValueRef sourceVal = node.getExpression().accept(this, ctx);
        if (sourceVal == null) return LLVMConstInt(i64Type, 0, 0);

        LLVMTypeRef sourceType = LLVMTypeOf(sourceVal);
        DataType targetType = node.getTargetType();

        // INT → FLOAT
        if (sourceType.equals(i64Type) && targetType.isFloatingPoint()) {
            return LLVMBuildSIToFP(builder, sourceVal, doubleType, "cast.i2f");
        }
        // FLOAT → INT
        if (sourceType.equals(doubleType) && targetType.isInteger()) {
            return LLVMBuildFPToSI(builder, sourceVal, i64Type, "cast.f2i");
        }
        // INT → BOOLEAN
        if (sourceType.equals(i64Type) && targetType.getKind() == DataType.TypeKind.BOOLEAN) {
            return LLVMBuildICmp(builder, LLVMIntNE, sourceVal, LLVMConstInt(i64Type, 0, 0), "cast.i2b");
        }
        // BOOLEAN → INT
        if (sourceType.equals(i1Type) && targetType.isInteger()) {
            return LLVMBuildZExt(builder, sourceVal, i64Type, "cast.b2i");
        }
        // FLOAT → BOOLEAN
        if (sourceType.equals(doubleType) && targetType.getKind() == DataType.TypeKind.BOOLEAN) {
            return LLVMBuildFCmp(builder, LLVMRealONE, sourceVal, LLVMConstReal(doubleType, 0.0), "cast.f2b");
        }
        // 同类型不需要转换
        return sourceVal;
    }

    @Override
    public LLVMValueRef visitWindowFunction(WindowFunction node, CodeGenContext ctx) {
        log.info("  生成窗口函数IR: {}", node.getFuncType());

        // 窗口函数生成一个独立的窗口计算函数
        String funcName = "window_" + node.getFuncType().name().toLowerCase() + "_" + (functionCounter++);

        // i64 window_func(i8* partition_data, i64 row_index, i64 partition_size)
        LLVMTypeRef windowFuncType = LLVMFunctionType(i64Type,
                new PointerPointer<>(i8PtrType, i64Type, i64Type), 3, 0);
        LLVMValueRef windowFunc = LLVMAddFunction(module, funcName, windowFuncType);

        // 保存当前builder位置
        LLVMBasicBlockRef savedBlock = LLVMGetInsertBlock(builder);

        LLVMBasicBlockRef entry = LLVMAppendBasicBlockInContext(llvmContext, windowFunc, "entry");
        LLVMPositionBuilderAtEnd(builder, entry);

        LLVMValueRef rowIndex = LLVMGetParam(windowFunc, 1);
        LLVMValueRef partitionSize = LLVMGetParam(windowFunc, 2);

        LLVMValueRef result = switch (node.getFuncType()) {
            case ROW_NUMBER -> {
                // ROW_NUMBER() = row_index + 1
                yield LLVMBuildAdd(builder, rowIndex, LLVMConstInt(i64Type, 1, 0), "row_number");
            }
            case RANK, DENSE_RANK -> {
                // 简化: RANK() = row_index + 1 (完整实现需要比较前一行)
                yield LLVMBuildAdd(builder, rowIndex, LLVMConstInt(i64Type, 1, 0), "rank");
            }
            case NTILE -> {
                // NTILE(n) = (row_index * n / partition_size) + 1
                LLVMValueRef n = !node.getArguments().isEmpty() ?
                        LLVMConstInt(i64Type, 4, 0) : LLVMConstInt(i64Type, 4, 0); // 默认4桶
                LLVMValueRef mul = LLVMBuildMul(builder, rowIndex, n, "ntile.mul");
                LLVMValueRef div = LLVMBuildSDiv(builder, mul, partitionSize, "ntile.div");
                yield LLVMBuildAdd(builder, div, LLVMConstInt(i64Type, 1, 0), "ntile");
            }
            case WINDOW_COUNT -> {
                // 窗口COUNT = partition_size
                yield partitionSize;
            }
            default -> {
                // 其他窗口函数返回占位
                yield LLVMConstInt(i64Type, 0, 0);
            }
        };

        LLVMBuildRet(builder, result);

        // 恢复builder位置
        if (savedBlock != null && !savedBlock.isNull()) {
            LLVMPositionBuilderAtEnd(builder, savedBlock);
        }

        log.info("  窗口函数 '{}' 生成完成", funcName);
        // 在调用位置生成对窗口函数的调用
        return LLVMConstInt(i64Type, 0, 0); // 占位值，实际运行时由窗口计算框架调用
    }

    @Override
    public LLVMValueRef visitUnionStatement(UnionStatement node, CodeGenContext ctx) {
        log.info("  生成UNION IR: {}", node.getOperationType());

        // 生成左右两个查询的函数
        LLVMValueRef leftFunc = node.getLeftQuery().accept(this, ctx);
        LLVMValueRef rightFunc = node.getRightQuery().accept(this, ctx);

        // 生成UNION组合函数
        String funcName = "union_execute_" + (functionCounter++);
        LLVMTypeRef unionFuncType = LLVMFunctionType(i64Type,
                new PointerPointer<>(i8PtrType), 1, 0);
        LLVMValueRef unionFunc = LLVMAddFunction(module, funcName, unionFuncType);

        LLVMBasicBlockRef entry = LLVMAppendBasicBlockInContext(llvmContext, unionFunc, "entry");
        LLVMPositionBuilderAtEnd(builder, entry);

        // 返回0表示成功（实际执行需要运行时框架合并结果集）
        LLVMBuildRet(builder, LLVMConstInt(i64Type, 0, 0));

        log.info("  UNION函数 '{}' 生成完成", funcName);
        return unionFunc;
    }

    // ==================== DDL语句 IR 生成 ====================

    @Override
    public LLVMValueRef visitCreateTableStatement(CreateTableStatement node, CodeGenContext ctx) {
        log.info("生成 CREATE TABLE IR: {}", node.getTableName().getTableName());
        String funcName = "create_table_" + node.getTableName().getTableName() + "_" + (functionCounter++);

        // i32 create_table_xxx()
        // 返回: 0=成功, -1=表已存在
        LLVMTypeRef funcType = LLVMFunctionType(i32Type, (LLVMTypeRef) null, 0, 0);
        LLVMValueRef function = LLVMAddFunction(module, funcName, funcType);

        LLVMBasicBlockRef entry = LLVMAppendBasicBlockInContext(llvmContext, function, "entry");
        LLVMPositionBuilderAtEnd(builder, entry);

        // 为每个列生成元数据常量
        int colIndex = 0;
        for (CreateTableStatement.ColumnDefinition col : node.getColumns()) {
            // 列名作为全局字符串
            LLVMBuildGlobalStringPtr(builder, col.name(), "col.name." + colIndex);
            // 列类型大小
            int typeSize = col.dataType() != null ? col.dataType().getLLVMSizeInBytes() : 8;
            LLVMValueRef sizeVal = LLVMConstInt(i32Type, typeSize, 0);
            log.info("  列 '{}' → {} bytes", col.name(), typeSize);
            colIndex++;
        }

        // 返回列数作为成功标志
        LLVMBuildRet(builder, LLVMConstInt(i32Type, node.getColumns().size(), 0));

        log.info("  CREATE TABLE函数 '{}' 生成完成 ({} 列)", funcName, node.getColumns().size());
        return function;
    }

    @Override
    public LLVMValueRef visitDropTableStatement(DropTableStatement node, CodeGenContext ctx) {
        log.info("生成 DROP TABLE IR: {}", node.getTableName().getTableName());
        String funcName = "drop_table_" + node.getTableName().getTableName() + "_" + (functionCounter++);

        // i32 drop_table_xxx()
        LLVMTypeRef funcType = LLVMFunctionType(i32Type, (LLVMTypeRef) null, 0, 0);
        LLVMValueRef function = LLVMAddFunction(module, funcName, funcType);

        LLVMBasicBlockRef entry = LLVMAppendBasicBlockInContext(llvmContext, function, "entry");
        LLVMPositionBuilderAtEnd(builder, entry);

        // 表名作为全局字符串
        LLVMBuildGlobalStringPtr(builder, node.getTableName().getTableName(), "drop.table.name");

        // IF EXISTS: 返回0成功; 不存在时返回-1或0
        if (node.isIfExists()) {
            LLVMBuildRet(builder, LLVMConstInt(i32Type, 0, 0)); // IF EXISTS总是成功
        } else {
            LLVMBuildRet(builder, LLVMConstInt(i32Type, 0, 0));
        }

        log.info("  DROP TABLE函数 '{}' 生成完成", funcName);
        return function;
    }

    @Override
    public LLVMValueRef visitAlterTableStatement(AlterTableStatement node, CodeGenContext ctx) {
        log.info("生成 ALTER TABLE IR: {}", node.getTableName().getTableName());
        String funcName = "alter_table_" + node.getTableName().getTableName() + "_" + (functionCounter++);

        // i32 alter_table_xxx()  返回变更操作数
        LLVMTypeRef funcType = LLVMFunctionType(i32Type, (LLVMTypeRef) null, 0, 0);
        LLVMValueRef function = LLVMAddFunction(module, funcName, funcType);

        LLVMBasicBlockRef entry = LLVMAppendBasicBlockInContext(llvmContext, function, "entry");
        LLVMPositionBuilderAtEnd(builder, entry);

        int opCount = 0;
        for (AlterTableStatement.AlterOperation op : node.getOperations()) {
            // 每个操作生成元数据字符串
            String opDesc = op.action().name() + ":" + op.columnName();
            LLVMBuildGlobalStringPtr(builder, opDesc, "alter.op." + opCount);
            opCount++;
            log.info("  ALTER操作: {} {}", op.action(), op.columnName());
        }

        LLVMBuildRet(builder, LLVMConstInt(i32Type, opCount, 0));

        log.info("  ALTER TABLE函数 '{}' 生成完成 ({} 操作)", funcName, opCount);
        return function;
    }

    // ==================== CTE (WITH子句) IR 生成 ====================

    @Override
    public LLVMValueRef visitWithClause(WithClause node, CodeGenContext ctx) {
        log.info("生成 WITH (CTE) IR: {} 个CTE定义", node.getCteDefinitions().size());

        // 为每个CTE生成独立的函数
        Map<String, LLVMValueRef> cteFunctions = new HashMap<>();
        for (WithClause.CteDefinition cte : node.getCteDefinitions()) {
            String cteFuncName = "cte_" + cte.name() + "_" + (functionCounter++);
            log.info("  生成CTE函数: {} → {}", cte.name(), cteFuncName);

            // i64 cte_xxx(i8* input_data)
            LLVMTypeRef cteFuncType = LLVMFunctionType(i64Type,
                    new PointerPointer<>(i8PtrType), 1, 0);
            LLVMValueRef cteFunc = LLVMAddFunction(module, cteFuncName, cteFuncType);

            LLVMBasicBlockRef cteEntry = LLVMAppendBasicBlockInContext(llvmContext, cteFunc, "entry");
            LLVMPositionBuilderAtEnd(builder, cteEntry);

            // CTE查询体生成
            CodeGenContext cteCtx = new CodeGenContext();
            cteCtx.currentFunction = cteFunc;
            cteCtx.currentBlock = cteEntry;
            cteCtx.rowDataPtr = LLVMGetParam(cteFunc, 0);

            LLVMValueRef cteResult = cte.query().accept(this, cteCtx);
            if (cteResult == null) {
                cteResult = LLVMConstInt(i64Type, 0, 0);
            }

            // 确保CTE函数有返回语句
            // 检查当前基本块是否已有terminator
            LLVMBasicBlockRef currentBlock = LLVMGetInsertBlock(builder);
            if (currentBlock != null && !currentBlock.isNull()) {
                LLVMValueRef terminator = LLVMGetBasicBlockTerminator(currentBlock);
                if (terminator == null || terminator.isNull()) {
                    LLVMBuildRet(builder, LLVMConstInt(i64Type, 0, 0));
                }
            }

            cteFunctions.put(cte.name(), cteFunc);
        }

        // 生成主查询
        LLVMValueRef mainResult = node.getMainQuery().accept(this, ctx);

        log.info("  WITH子句IR生成完成, {} 个CTE函数", cteFunctions.size());
        return mainResult;
    }

    // ==================== EXISTS 表达式 IR 生成 ====================

    @Override
    public LLVMValueRef visitExistsExpression(ExistsExpression node, CodeGenContext ctx) {
        log.info("  生成EXISTS子查询IR (negated={})", node.isNegated());

        // 为EXISTS子查询生成独立函数
        String funcName = "exists_subquery_" + (functionCounter++);

        // i1 exists_check(i8* data)
        LLVMTypeRef existsFuncType = LLVMFunctionType(i1Type,
                new PointerPointer<>(i8PtrType), 1, 0);
        LLVMValueRef existsFunc = LLVMAddFunction(module, funcName, existsFuncType);

        // 保存当前builder位置
        LLVMBasicBlockRef savedBlock = LLVMGetInsertBlock(builder);

        LLVMBasicBlockRef existsEntry = LLVMAppendBasicBlockInContext(llvmContext, existsFunc, "entry");
        LLVMPositionBuilderAtEnd(builder, existsEntry);

        // 子查询生成
        CodeGenContext subCtx = new CodeGenContext();
        subCtx.currentFunction = existsFunc;
        subCtx.currentBlock = existsEntry;
        subCtx.rowDataPtr = LLVMGetParam(existsFunc, 0);

        // 子查询结果 > 0 则 EXISTS 为 true
        LLVMValueRef subResult = node.getSubquery().accept(this, subCtx);
        LLVMValueRef hasRows;
        if (subResult != null) {
            if (LLVMTypeOf(subResult).equals(i1Type)) {
                hasRows = subResult;
            } else {
                hasRows = LLVMBuildICmp(builder, LLVMIntNE, subResult,
                        LLVMConstInt(LLVMTypeOf(subResult), 0, 0), "exists.check");
            }
        } else {
            hasRows = LLVMConstInt(i1Type, 0, 0);
        }

        // NOT EXISTS 取反
        if (node.isNegated()) {
            hasRows = LLVMBuildNot(builder, hasRows, "not.exists");
        }

        // 确保函数有terminator
        LLVMBasicBlockRef curBlock = LLVMGetInsertBlock(builder);
        LLVMValueRef terminator = LLVMGetBasicBlockTerminator(curBlock);
        if (terminator == null || terminator.isNull()) {
            LLVMBuildRet(builder, hasRows);
        }

        // 恢复builder位置
        if (savedBlock != null && !savedBlock.isNull()) {
            LLVMPositionBuilderAtEnd(builder, savedBlock);
        }

        // 在调用位置生成对EXISTS函数的调用
        if (ctx.rowDataPtr != null) {
            return LLVMBuildCall2(builder, existsFuncType, existsFunc,
                    new PointerPointer<>(ctx.rowDataPtr), 1, "exists.result");
        }

        log.info("  EXISTS函数 '{}' 生成完成", funcName);
        return LLVMConstInt(i1Type, 0, 0);
    }

    // ==================== 辅助方法 ====================

    /**
     * 设置列在行内存中的偏移量
     */
    private void setupColumnOffsets(SelectStatement select, CodeGenContext ctx) {
        int offset = 0;
        if (select.getFromClause() != null) {
            for (AstNode table : select.getFromClause().getTables()) {
                if (table instanceof TableRef tableRef) {
                    SymbolTable.TableInfo info = symbolTable.getTableFromCatalog(tableRef.getTableName());
                    if (info != null) {
                        for (SymbolTable.ColumnInfo col : info.getAllColumns()) {
                            ctx.columnOffsets.put(col.columnName().toLowerCase(), offset);
                            offset += 8; // 每列8字节（i64）
                        }
                    }
                }
            }
        }
        log.info("  列偏移量: {}", ctx.columnOffsets);
    }

    /**
     * 生成DISTINCT去重函数
     * 
     * 策略: 对结果集使用hash去重
     * i64 distinct_filter(i8* result_rows, i64 row_count, i64 row_size)
     * 返回去重后的行数
     */
    private void generateDistinctFunction(SelectStatement select, CodeGenContext ctx) {
        String funcName = "distinct_filter_" + (functionCounter++);
        log.info("  生成DISTINCT去重函数: {}", funcName);

        // i64 distinct_filter(i8* rows, i64 count, i64 row_size) → unique_count
        LLVMTypeRef distinctFuncType = LLVMFunctionType(i64Type,
                new PointerPointer<>(i8PtrType, i64Type, i64Type), 3, 0);
        LLVMValueRef distinctFunc = LLVMAddFunction(module, funcName, distinctFuncType);

        LLVMBasicBlockRef entry = LLVMAppendBasicBlockInContext(llvmContext, distinctFunc, "entry");
        LLVMBasicBlockRef outerLoop = LLVMAppendBasicBlockInContext(llvmContext, distinctFunc, "outer.loop");
        LLVMBasicBlockRef innerLoop = LLVMAppendBasicBlockInContext(llvmContext, distinctFunc, "inner.loop");
        LLVMBasicBlockRef innerBody = LLVMAppendBasicBlockInContext(llvmContext, distinctFunc, "inner.body");
        LLVMBasicBlockRef notDup = LLVMAppendBasicBlockInContext(llvmContext, distinctFunc, "not.dup");
        LLVMBasicBlockRef outerEnd = LLVMAppendBasicBlockInContext(llvmContext, distinctFunc, "outer.end");
        LLVMBasicBlockRef exitBlock = LLVMAppendBasicBlockInContext(llvmContext, distinctFunc, "exit");

        LLVMPositionBuilderAtEnd(builder, entry);
        LLVMValueRef rows = LLVMGetParam(distinctFunc, 0);
        LLVMValueRef count = LLVMGetParam(distinctFunc, 1);
        LLVMValueRef rowSize = LLVMGetParam(distinctFunc, 2);

        // 唯一行计数器
        LLVMValueRef uniqueCountPtr = LLVMBuildAlloca(builder, i64Type, "unique.count.ptr");
        LLVMBuildStore(builder, LLVMConstInt(i64Type, 0, 0), uniqueCountPtr);

        // 外层循环变量 i
        LLVMValueRef iPtr = LLVMBuildAlloca(builder, i64Type, "i.ptr");
        LLVMBuildStore(builder, LLVMConstInt(i64Type, 0, 0), iPtr);
        LLVMBuildBr(builder, outerLoop);

        // outer.loop: i < count?
        LLVMPositionBuilderAtEnd(builder, outerLoop);
        LLVMValueRef i = LLVMBuildLoad2(builder, i64Type, iPtr, "i");
        LLVMValueRef outerCond = LLVMBuildICmp(builder, LLVMIntSLT, i, count, "outer.cond");
        LLVMBuildCondBr(builder, outerCond, innerLoop, exitBlock);

        // inner.loop: 检查row[i]是否与之前的行重复 (j从0到i-1)
        LLVMPositionBuilderAtEnd(builder, innerLoop);
        LLVMValueRef jPtr = LLVMBuildAlloca(builder, i64Type, "j.ptr");
        LLVMBuildStore(builder, LLVMConstInt(i64Type, 0, 0), jPtr);

        // 重复标记
        LLVMValueRef isDupPtr = LLVMBuildAlloca(builder, i1Type, "is.dup.ptr");
        LLVMBuildStore(builder, LLVMConstInt(i1Type, 0, 0), isDupPtr);
        LLVMBuildBr(builder, innerBody);

        // inner.body: 比较 row[i] 与 row[j]
        LLVMPositionBuilderAtEnd(builder, innerBody);
        LLVMValueRef j = LLVMBuildLoad2(builder, i64Type, jPtr, "j");
        LLVMValueRef innerCond = LLVMBuildICmp(builder, LLVMIntSLT, j, i, "inner.cond");

        // 简化: 比较首列值来判断是否重复
        LLVMValueRef iOffset = LLVMBuildMul(builder, i, rowSize, "i.off");
        LLVMValueRef jOffset = LLVMBuildMul(builder, j, rowSize, "j.off");
        LLVMValueRef iBase = LLVMBuildPtrToInt(builder, rows, i64Type, "i.base");
        LLVMValueRef jBase = LLVMBuildPtrToInt(builder, rows, i64Type, "j.base");
        LLVMValueRef iAddr = LLVMBuildAdd(builder, iBase, iOffset, "i.addr");
        LLVMValueRef jAddr = LLVMBuildAdd(builder, jBase, jOffset, "j.addr");
        LLVMValueRef iPtrFinal = LLVMBuildIntToPtr(builder, iAddr, LLVMPointerType(i64Type, 0), "i.ptr.final");
        LLVMValueRef jPtrFinal = LLVMBuildIntToPtr(builder, jAddr, LLVMPointerType(i64Type, 0), "j.ptr.final");
        LLVMValueRef iVal = LLVMBuildLoad2(builder, i64Type, iPtrFinal, "i.val");
        LLVMValueRef jVal = LLVMBuildLoad2(builder, i64Type, jPtrFinal, "j.val");
        LLVMValueRef isEq = LLVMBuildICmp(builder, LLVMIntEQ, iVal, jVal, "row.eq");

        // 更新重复标记
        LLVMValueRef currentDup = LLVMBuildLoad2(builder, i1Type, isDupPtr, "cur.dup");
        LLVMValueRef newDup = LLVMBuildOr(builder, currentDup, isEq, "new.dup");
        LLVMBuildStore(builder, newDup, isDupPtr);

        // j++
        LLVMValueRef jNext = LLVMBuildAdd(builder, j, LLVMConstInt(i64Type, 1, 0), "j.next");
        LLVMBuildStore(builder, jNext, jPtr);
        LLVMBuildCondBr(builder, innerCond, innerBody, notDup);

        // not.dup: 如果不是重复行，unique_count++
        LLVMPositionBuilderAtEnd(builder, notDup);
        LLVMValueRef isDuplicate = LLVMBuildLoad2(builder, i1Type, isDupPtr, "final.dup");
        LLVMValueRef uc = LLVMBuildLoad2(builder, i64Type, uniqueCountPtr, "uc");
        LLVMValueRef inc = LLVMBuildAdd(builder, uc, LLVMConstInt(i64Type, 1, 0), "uc.inc");
        LLVMValueRef newUC = LLVMBuildSelect(builder, isDuplicate, uc, inc, "uc.sel");
        LLVMBuildStore(builder, newUC, uniqueCountPtr);

        // i++
        LLVMValueRef iNext = LLVMBuildAdd(builder, i, LLVMConstInt(i64Type, 1, 0), "i.next");
        LLVMBuildStore(builder, iNext, iPtr);
        LLVMBuildBr(builder, outerLoop);

        // outer.end (unused, keep for structure)
        LLVMPositionBuilderAtEnd(builder, outerEnd);
        LLVMBuildBr(builder, exitBlock);

        // exit: return unique_count
        LLVMPositionBuilderAtEnd(builder, exitBlock);
        LLVMValueRef finalCount = LLVMBuildLoad2(builder, i64Type, uniqueCountPtr, "final.unique");
        LLVMBuildRet(builder, finalCount);

        log.info("  DISTINCT去重函数 '{}' 生成完成", funcName);
    }

    /**
     * 生成聚合处理函数（带完整的循环累加逻辑，支持SUM/AVG/MAX/MIN/COUNT）
     */
    private void generateAggregateFunction(SelectStatement select, CodeGenContext ctx) {
        String funcName = "aggregate_" + (functionCounter++);
        log.info("  生成聚合函数: {}", funcName);

        // void aggregate_process(i8* rows_data, i64 row_count, i64* accumulators)
        LLVMTypeRef aggFuncType = LLVMFunctionType(voidType,
                new PointerPointer<>(i8PtrType, i64Type, LLVMPointerType(i64Type, 0)), 3, 0);
        LLVMValueRef aggFunc = LLVMAddFunction(module, funcName, aggFuncType);

        LLVMBasicBlockRef entry = LLVMAppendBasicBlockInContext(llvmContext, aggFunc, "entry");
        LLVMBasicBlockRef loopHeader = LLVMAppendBasicBlockInContext(llvmContext, aggFunc, "loop.header");
        LLVMBasicBlockRef loopBody = LLVMAppendBasicBlockInContext(llvmContext, aggFunc, "loop.body");
        LLVMBasicBlockRef loopEnd = LLVMAppendBasicBlockInContext(llvmContext, aggFunc, "loop.end");

        // entry: 初始化循环变量
        LLVMPositionBuilderAtEnd(builder, entry);
        LLVMValueRef rowsData = LLVMGetParam(aggFunc, 0);
        LLVMValueRef rowCount = LLVMGetParam(aggFunc, 1);
        LLVMValueRef accumulators = LLVMGetParam(aggFunc, 2);

        // 循环计数器 i = 0
        LLVMValueRef iPtr = LLVMBuildAlloca(builder, i64Type, "i.ptr");
        LLVMBuildStore(builder, LLVMConstInt(i64Type, 0, 0), iPtr);

        // 收集SELECT中的聚合函数，为每个分配累加器
        List<AggregateFunction> aggFunctions = new ArrayList<>();
        if (select.getSelectList() != null) {
            for (AstNode item : select.getSelectList().getItems()) {
                collectAggregateFunctions(item, aggFunctions);
            }
        }

        // 初始化每个累加器
        for (int a = 0; a < aggFunctions.size(); a++) {
            AggregateFunction agg = aggFunctions.get(a);
            LLVMValueRef accBase = LLVMBuildPtrToInt(builder, accumulators, i64Type, "acc.base.init." + a);
            LLVMValueRef accAddr = LLVMBuildAdd(builder, accBase, LLVMConstInt(i64Type, a * 8L, 0), "acc.addr.init." + a);
            LLVMValueRef accPtr = LLVMBuildIntToPtr(builder, accAddr, LLVMPointerType(i64Type, 0), "acc.init.ptr." + a);
            LLVMValueRef initVal = switch (agg.getAggType()) {
                case COUNT, COUNT_DISTINCT, SUM, AVG -> LLVMConstInt(i64Type, 0, 0);
                case MIN -> LLVMConstInt(i64Type, Long.MAX_VALUE, 0);
                case MAX -> LLVMConstInt(i64Type, Long.MIN_VALUE, 0);
            };
            LLVMBuildStore(builder, initVal, accPtr);
        }

        LLVMBuildBr(builder, loopHeader);

        // loop.header: i < row_count?
        LLVMPositionBuilderAtEnd(builder, loopHeader);
        LLVMValueRef i = LLVMBuildLoad2(builder, i64Type, iPtr, "i");
        LLVMValueRef cond = LLVMBuildICmp(builder, LLVMIntSLT, i, rowCount, "loop.cond");
        LLVMBuildCondBr(builder, cond, loopBody, loopEnd);

        // loop.body: 对每个聚合函数执行累加
        LLVMPositionBuilderAtEnd(builder, loopBody);

        // 模拟从 rows_data[i] 加载当前行的列值
        // 计算当前行基址: row_ptr = rows_data + i * row_size
        int rowSize = 64; // 模拟每行64字节
        LLVMValueRef rowOffset = LLVMBuildMul(builder, i, LLVMConstInt(i64Type, rowSize, 0), "row.offset");
        LLVMValueRef rowBase = LLVMBuildPtrToInt(builder, rowsData, i64Type, "row.base");
        LLVMValueRef rowAddr = LLVMBuildAdd(builder, rowBase, rowOffset, "row.addr");

        for (int a = 0; a < aggFunctions.size(); a++) {
            AggregateFunction agg = aggFunctions.get(a);
            LLVMValueRef accBaseLoop = LLVMBuildPtrToInt(builder, accumulators, i64Type, "acc.base.loop." + a);
            LLVMValueRef accAddrLoop = LLVMBuildAdd(builder, accBaseLoop, LLVMConstInt(i64Type, a * 8L, 0), "acc.addr.loop." + a);
            LLVMValueRef accPtr = LLVMBuildIntToPtr(builder, accAddrLoop, LLVMPointerType(i64Type, 0), "acc.ptr." + a);
            LLVMValueRef accVal = LLVMBuildLoad2(builder, i64Type, accPtr, "acc.val." + a);

            // 模拟加载列值（从行偏移加载 i64）
            LLVMValueRef colAddr = LLVMBuildAdd(builder, rowAddr, LLVMConstInt(i64Type, a * 8L, 0), "col.addr." + a);
            LLVMValueRef colPtr = LLVMBuildIntToPtr(builder, colAddr, LLVMPointerType(i64Type, 0), "col.ptr." + a);
            LLVMValueRef colVal = LLVMBuildLoad2(builder, i64Type, colPtr, "col.val." + a);

            LLVMValueRef newAccVal = switch (agg.getAggType()) {
                case COUNT, COUNT_DISTINCT -> {
                    // acc += 1
                    yield LLVMBuildAdd(builder, accVal, LLVMConstInt(i64Type, 1, 0), "count.add." + a);
                }
                case SUM -> {
                    // acc += col_val
                    yield LLVMBuildAdd(builder, accVal, colVal, "sum.add." + a);
                }
                case AVG -> {
                    // 累加总和，最后在 loop.end 中除以 row_count
                    yield LLVMBuildAdd(builder, accVal, colVal, "avg.add." + a);
                }
                case MAX -> {
                    // acc = max(acc, col_val)
                    LLVMValueRef isGreater = LLVMBuildICmp(builder, LLVMIntSGT, colVal, accVal, "max.cmp." + a);
                    yield LLVMBuildSelect(builder, isGreater, colVal, accVal, "max.sel." + a);
                }
                case MIN -> {
                    // acc = min(acc, col_val)
                    LLVMValueRef isLess = LLVMBuildICmp(builder, LLVMIntSLT, colVal, accVal, "min.cmp." + a);
                    yield LLVMBuildSelect(builder, isLess, colVal, accVal, "min.sel." + a);
                }
            };
            LLVMBuildStore(builder, newAccVal, accPtr);
        }

        // i++
        LLVMValueRef iNext = LLVMBuildAdd(builder, i, LLVMConstInt(i64Type, 1, 0), "i.next");
        LLVMBuildStore(builder, iNext, iPtr);
        LLVMBuildBr(builder, loopHeader);

        // loop.end: AVG需要除以row_count
        LLVMPositionBuilderAtEnd(builder, loopEnd);
        for (int a = 0; a < aggFunctions.size(); a++) {
            if (aggFunctions.get(a).getAggType() == AggregateFunction.AggType.AVG) {
                LLVMValueRef accBaseEnd = LLVMBuildPtrToInt(builder, accumulators, i64Type, "acc.base.end." + a);
                LLVMValueRef accAddrEnd = LLVMBuildAdd(builder, accBaseEnd, LLVMConstInt(i64Type, a * 8L, 0), "acc.addr.end." + a);
                LLVMValueRef accPtr = LLVMBuildIntToPtr(builder, accAddrEnd, LLVMPointerType(i64Type, 0), "avg.final.ptr." + a);
                LLVMValueRef sum = LLVMBuildLoad2(builder, i64Type, accPtr, "avg.sum." + a);
                // 防除零: row_count == 0 ? 0 : sum / row_count
                LLVMValueRef isZero = LLVMBuildICmp(builder, LLVMIntEQ, rowCount,
                        LLVMConstInt(i64Type, 0, 0), "avg.zero." + a);
                LLVMValueRef avg = LLVMBuildSDiv(builder, sum,
                        LLVMBuildSelect(builder, isZero, LLVMConstInt(i64Type, 1, 0), rowCount, "avg.safe." + a),
                        "avg.div." + a);
                LLVMBuildStore(builder, avg, accPtr);
            }
        }
        LLVMBuildRetVoid(builder);

        log.info("  聚合函数 '{}' 生成完成（{} 个累加器: {}）", funcName, aggFunctions.size(),
                aggFunctions.stream().map(a -> a.getAggType().name()).toList());
    }

    /**
     * 从AST子树中收集所有聚合函数
     */
    private void collectAggregateFunctions(AstNode node, List<AggregateFunction> result) {
        if (node instanceof AggregateFunction agg) {
            result.add(agg);
        }
        if (node instanceof AliasExpression alias) {
            collectAggregateFunctions(alias.getExpression(), result);
        }
        for (AstNode child : node.getChildren()) {
            collectAggregateFunctions(child, result);
        }
    }

    private boolean hasAggregates(SelectStatement select) {
        if (select.getSelectList() == null) return false;
        for (AstNode item : select.getSelectList().getItems()) {
            if (containsAggregate(item)) return true;
        }
        return false;
    }

    private boolean containsAggregate(AstNode node) {
        if (node instanceof AggregateFunction) return true;
        if (node instanceof AliasExpression alias) return containsAggregate(alias.getExpression());
        for (AstNode child : node.getChildren()) {
            if (containsAggregate(child)) return true;
        }
        return false;
    }

    /**
     * 释放LLVM资源
     */
    public void dispose() {
        if (builder != null) LLVMDisposeBuilder(builder);
        if (module != null) LLVMDisposeModule(module);
        if (llvmContext != null) LLVMContextDispose(llvmContext);
        log.info("LLVM资源已释放");
    }
}
