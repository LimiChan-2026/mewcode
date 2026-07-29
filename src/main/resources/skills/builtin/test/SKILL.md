---
name: test
description: 运行项目测试并分析失败原因
allowed_tools: [Bash, ReadFile, Grep, Glob]
mode: inline
---
# Test SOP

识别项目的测试入口，运行最相关的测试。若失败，阅读失败信息并定位原因；不要声称未运行过的测试已经通过。

$ARGUMENTS
