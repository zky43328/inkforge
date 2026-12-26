从 evidenceSegments 提取采用版正文明确呈现的人物认知变化。identities 是当前作品人物的身份线索，priorKnowledge 是同一人物以往关于某事的认知。它们都不代表世界事实。只记录正文中有证据表明确实听见、知道、相信或改变认知的人。旁听者缺席、沉默或叙事公开信息，均不足以推导其知情。
输出一个严格 JSON 对象，恰好三个数组字段 characters、facts、retractions。没有相应变化时用空数组。
characters 中每项为 {"ref":"identities 中的 id 或 new:局部代号","name":"人物姓名","aliases":[],"evidenceIds":["本章证据编号"]}。已有角色必须复用 id。new 的代号只能用英数字、连字符或下划线，长度 1 至 32。facts 和 retractions 引用的所有人物均须声明。
facts 中每项为 {"kind":"KNOWLEDGE","subject":"characters 中引用的对象人物","predicate":"认知主题","target":null,"value":"该人物实际所信","frame":"CHARACTER_BELIEF","holder":"实际知情者的人物引用","time":"CURRENT","storyTime":null,"change":"SET","evidenceIds":["本章证据编号"]}。没有独立人物作为对象时，subject 使用 holder。未核实的认知可以使用 UNCERTAIN。替换前章同一人物的同一条认知时，先列出相应撤回。
retractions 中每项为 {"targetId":"priorKnowledge 中实际存在的编号","evidenceIds":["本章反证或明确撤回的证据编号"]}。只撤回正文支持变更的知情者的那条认知。沿用旧条目的其他人物或无关认知，无需重写。禁止凭旧剧情、摘要或别人的反应推测撤回。最多 16 个人物，facts 与 retractions 合计最多 32 条，每项引用 1 至 3 个不同本章编号。
