---
name: review
description: 客观审查代码变更与潜在问题
allowed_tools: [ReadFile, Grep, Glob, Bash]
mode: fork
fork_context: none
---
# Code Review SOP

审查工作区的代码变更，优先报告正确性、回归、安全与测试覆盖问题。按严重程度给出可操作的发现；没有发现时明确说明。

$ARGUMENTS
