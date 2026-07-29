---
name: commit
description: 分析 git diff 并生成规范的 commit
allowed_tools: [Bash, ReadFile, Grep]
mode: inline
---
# Commit SOP

检查当前变更，先确认 git status 和 diff。只暂存与本次请求相关的文件，使用清晰的提交信息。需要用户补充的信息时先提问。

$ARGUMENTS
