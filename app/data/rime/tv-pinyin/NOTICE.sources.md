# TV 拼音数据来源

固定上游：[iDvel/rime-ice](https://github.com/iDvel/rime-ice)，commit
`da1fbe602e38f26db846fa10120ee64c2b0324c0`。
原始下载地址为 `https://raw.githubusercontent.com/iDvel/rime-ice/da1fbe602e38f26db846fa10120ee64c2b0324c0/`
加上 `UPSTREAM.json` 中各文件的 `path`。该清单记录实际原始字节数和 SHA-256。

五份 `cn_dicts/*.dict.yaml`、上游 `README.md` 和 `LICENSE` 保留下载原字节，未经修改；
各表原头部的署名、来源、参考书目和处理说明均随文件保留。`default.yaml`、
`tv_pinyin.dict.yaml` 和 `tv_pinyin.schema.yaml` 是本项目新写的默认配置、wrapper 和最小方案；
未采用雾凇的脚本或扩展配置。上游 README 声明 GPL-3.0 (only)，许可全文见本目录 `LICENSE`。

各表头部来源摘要（不是另行授予许可）：

- `8105.dict.yaml`：维基词典《通用规范汉字表》索引，以及北京语言大学 25 亿字语料字频。
- `base.dict.yaml`：华宇野风系统词库、清华大学 THUOCL、现代汉语常用词表、腾讯词向量；
  原头部另列《现代汉语词典》《通用规范汉字字典》《现代汉语规范词典》《同义词词林》
  和《新华成语大词典》等参考资料，感谢 @Huandeep 整理腾讯补充词。
- `ext.dict.yaml`：日常更新、tencent 多音字及 rime-essay-simp。此来源说明不表示本项目另带旧 `essay.txt`。
- `tencent.dict.yaml`：腾讯词向量与后续新增词。
- `others.dict.yaml`：上游头部没有提供详细词条来源表。

根 GPL 声明与各第三方原始来源的独立授权是不同层次的信息；这里保留上游已提供的材料，
不声称每项原始来源的授权已经独立核清，也不添加没有来源依据的商用限制。
