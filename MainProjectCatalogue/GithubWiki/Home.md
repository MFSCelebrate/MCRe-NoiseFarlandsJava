# MCRe NoiseFarlandsJava Wiki
欢迎您来到 MCRe NoiseFarlandsJava 改版的知识库与资料中心，本 Github Wiki 旨在“作为一个边境之地 Mod的情况下，也要向用户展示 Minecraft 26.2 的深层功能原理”，并成为一个有关 **Minecraft 边境之地与距离现象** 的可参考资料库

> [!TIP]
> 你可以在这里看到 Minecraft 26.2 有关边境之地与距离现象以及其他深层的原理内容  
> 也可以看到点其他的

由于本项目的 Wiki 正在进行 **重构式编辑** ，导致其并不完善。

---
## 项目介绍与“为啥要做这个改版”
新版本在如下泛指 **26.3 Snapshot 1** 之后。  
本项目作为 Minecraft 改版之一，主要目标是助力新版本与其他版本的边境之地/距离现象探索，促进边境之地/距离现象的理论完善。  

此改版基于 Minecraft 26.2，一大原因是新版本具有完善的数据包系统和地形管线，相对于旧版本来说更加容易自定义生成器。  

其二是因为最近新版本边境之地回归，对于26.3 Snapshot 7~9之间的边境之地的理论完善不足，并且没有可用的偏移缩放，对于基岩版来说逆向工作麻烦，没有办法探索 1.17.20 之后的边境之地  

此改版将会尽可能解决这些问题。  

## 其他
哎呦我滴妈下次再也不 Force Push 了  
这个 NoiseInterpolator 算错16让我耗了几个小时说是  
冷知识我要做新视频，但管线bug太难绷了

## 项目目标
- [项目路线图](Project.RoadMap) - 展示从短到长期改版可能更新的内容

## 主要内容
这里会展示改版的一些关于边境之地与距离现象的知识点，也会展示改版的特殊功能。
### 开发调试
- [功能性测试与单元测试](Project.FuncAndUnitTest) - 解析改版的单元测试系统和功能性测试

### 配置编辑
- [功能总览](UserGuide.AllConfigPart) - 将改版所有功能集于一页讲  
  
- [世界生成器配置](UserGuide.WorldConfiguration) - 展示世界生成器编辑页面功能的完整指南与功能讲解
- [调试屏幕特殊信息与改动](UserGuide.DebugScreenInfo) - 展示并讲解关于调试面板新增的信息和专门的改动
- [调试控制台](UserGuide.DebugConsoleInfo) - 展示并讲解仅供调试使用的调试控制台

### Minecraft 内部方法及旧版本边境之地参考资料
- [Minecraft 1.18.1 渐消之地：成因链、逐位对照与本改版的还原](Project.Vanilla1181) - 解析 1.18.1 的渐消之地成因链（SHIFT 越界 → 样条 0×Infinity=NaN）、携带版 0.6.1 的条纹/切片之地，以及本改版的逐位还原方式
- [1.18 实验性快照 边境之地](https://b23.tv/JLLV0T3) - 展示关于 1.18 Experimental Snapshot 4 边境之地生成原理的讲解

### 与改版无关，但有完整推断链的可参考资料
- [26.3 Snapshot 3的改进透明显示崩溃特性](https://b23.tv/9yzDHM5) - 展示了为什么在 26.3 Snapshot 3 中打开改进透明显示扔出特殊物品导致的崩溃

### 改版使用的特殊工具
- [Refactor 256bit](UserGuide.Eight-PrecisionFP) - 展示改版使用的 **256bit Tools**

### 视频资料
- [请输入文本](https://b23.tv/GPverzs) - 点击输入文本，绝对不是 RickRoll()
- [点击观赏普通の史蒂夫复活后的视频](https://b23.tv/Bwjbu4I) - 其实几周前就有复活痕迹了

## 🔗 相关链接
- [中文 Minecraft Wiki](https://zh.minecraft.wiki/)
- [世上最全的 Minecraft 边境之地百科 (By SysWOWBrO3)](https://b23.tv/VALV2lB)