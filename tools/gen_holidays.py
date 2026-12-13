#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从公开数据集生成 `data/src/main/assets/holidays/<year>.md`。

## 为什么要有这个脚本

节假日这份数据以前是**手抄**进 md 的：每出一个节日问题就打开文件补一行，
于是出现"劳动节只标黄不标绿"（补了 festival 行漏了 holiday 行）、
"国庆节跨年份不显示"（漏了 recurring）这类治标不救本的补丁。

放假安排的权威来源只有一个：国务院办公厅每年发布的次年节假日安排。
`chinese-calendar` 把 2004 年至今的发文整理成了结构化数据（节假日 +
调休上班日），本脚本把它翻译成仓库的 md 格式——以后补年份、改错日期
都是重跑一次这个脚本，不再是手改文件。

## 数据源（三者都是公开的事实源）

| 源 | 提供什么 | 装法 |
|---|---|---|
| `chinese-calendar` | 法定节假日、调休上班日（2004–数据集当前年） | `pip install chinese-calendar` |
| `lunardate` | 农历节日：春节 / 端午 / 中秋 | `pip install lunardate` |
| `cnlunar` | 节气：清明 | `pip install cnlunar` |

**数据集不覆盖的年份不生成放假安排**：法定安排只以相应年度发文为准，
没有发文就没有 holiday / workday 行（`Holidays.isGreenDay` 只在周末、
没有放假数据时把周末标绿）。这不是遗漏，是需求原文
「法定放假安排只以相应年度数据为准，不能外推未来年份」。

中西常见固定节日（情人节 / 妇女节 / 万圣节 …）**不在**这个文件里：
它们由 `core-domain` 的 `Holidays.recurringFestivals` 跨年份提供。

## 用法

```powershell
python -m pip install chinese-calendar lunardate cnlunar
python -X utf8 tools/gen_holidays.py            # 干跑：打印将要写入的内容
python -X utf8 tools/gen_holidays.py --write    # 写盘
```

`--write` 会改 `assets/holidays/<year>.md`；这是受版本控制的出厂资产，
改完要连同伴生改动一起提交，别把生成结果留在工作区当临时文件。
"""
from __future__ import annotations

import argparse
import datetime as dt
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT_DIR = os.path.join(ROOT, "data", "src", "main", "assets", "holidays")

#: 默认生成的年份；命令行 `--years` 可覆盖。
DEFAULT_YEARS = (2026, 2027)

#: `chinese-calendar` 的英文法定节假日名 → 仓库用的中文名。
HOLIDAY_ZH = {
    "New Year's Day": "元旦",
    "Spring Festival": "春节",
    "Tomb-sweeping Day": "清明节",
    "Tomb Sweeping Day": "清明节",
    "Labour Day": "劳动节",
    "Dragon Boat Festival": "端午节",
    "Mid-autumn Festival": "中秋节",
    "National Day": "国庆节",
}

#: 固定阳历的法定节日：(月, 日, 名称)。节日当天直接就是这天。
FIXED_FESTIVALS = ((1, 1, "元旦"), (5, 1, "劳动节"), (10, 1, "国庆节"))

#: 农历法定节日：(农历月, 农历日, 名称)。
LUNAR_FESTIVALS = ((1, 1, "春节"), (5, 5, "端午节"), (8, 15, "中秋节"))

#: 节气节日：(节气名, 展示名)。清明是唯一按节气放假的法定节日。
SOLAR_TERM_FESTIVAL = ("清明", "清明节")

#: 行序：同一天先放假、再调休、再节日（与既有文件的顺序一致）。
KIND_ORDER = {"holiday": 0, "workday": 1, "festival": 2}


class Row:
    __slots__ = ("date", "name", "kind")

    def __init__(self, date: dt.date, name: str, kind: str) -> None:
        self.date, self.name, self.kind = date, name, kind

    def sort_key(self):
        return (self.date, KIND_ORDER[self.kind], self.name)

    def render(self) -> str:
        return f"| {self.date.isoformat()} | {self.name} | {self.kind} |"


def load_dataset():
    """三个数据源。缺哪个就明确报错，不静默跳过——静默跳过等于又回到手抄。"""
    try:
        from chinese_calendar import constants as cc_constants
    except ImportError:
        sys.exit("缺少数据集：python -m pip install chinese-calendar")
    try:
        from lunardate import LunarDate
    except ImportError:
        sys.exit("缺少数据集：python -m pip install lunardate")
    try:
        from cnlunar import Lunar
    except ImportError:
        sys.exit("缺少数据集：python -m pip install cnlunar")
    return cc_constants, LunarDate, Lunar


def rows_for_year(year: int, cc_constants, lunar_date_cls, cnlunar_cls) -> list[Row]:
    rows: list[Row] = []

    # 1) 法定节假日与调休上班日（权威数据，逐字翻译）
    for date, name in cc_constants.holidays.items():
        if date.year != year:
            continue
        zh = HOLIDAY_ZH.get(name)
        if zh is None:
            sys.exit(f"未知法定节假日名 {name!r}（{date}）：数据集升级了，请补 HOLIDAY_ZH")
        rows.append(Row(date, zh, "holiday"))
    for date, name in cc_constants.workdays.items():
        if date.year != year:
            continue
        zh = HOLIDAY_ZH.get(name, name)
        rows.append(Row(date, zh, "workday"))

    # 2) 节日当天的 festival 行（"那天过节"，与放不放假无关）
    for month, day, name in FIXED_FESTIVALS:
        rows.append(Row(dt.date(year, month, day), name, "festival"))
    for lmonth, lday, name in LUNAR_FESTIVALS:
        try:
            # lunardate 新旧 API：to_solar_date（新）/ toSolarDate（旧）
            to_solar = getattr(lunar_date_cls(year, lmonth, lday), "to_solar_date", None)
            solar = to_solar() if to_solar else lunar_date_cls(year, lmonth, lday).toSolarDate()
        except Exception as error:  # 超出农历表范围时明确失败
            sys.exit(f"{year} 年农历节日 {name} 换算失败：{error}")
        rows.append(Row(solar, name, "festival"))
    term_name, zh_name = SOLAR_TERM_FESTIVAL
    solar_terms = cnlunar_cls(dt.datetime(year, 6, 1, 12, 0)).thisYearSolarTermsDic
    if term_name not in solar_terms:
        sys.exit(f"{year} 年没有节气 {term_name}：节气算法不支持该年份")
    tmonth, tday = solar_terms[term_name]
    rows.append(Row(dt.date(year, tmonth, tday), zh_name, "festival"))

    rows.sort(key=Row.sort_key)
    return rows


DOC_COMMENT = """\
---
version: 2
kind: holidays
year: {year}
---

# {year}

`holiday` = 法定放假日 · `workday` = 调休上班日 · `festival` = 非放假的纪念日

> `festival` **不改变休息与否**，只提供名字：万圣节那天要上班，
> 所以它绝不能写成 `holiday`（那会让日历把它标绿，等于骗人）。
> 周末不落文件——周六周日由 `Holidays` 按日期算。

> **本文件由 `tools/gen_holidays.py` 从公开数据集生成，不要手改。**
> 放假安排来自 `chinese-calendar`（国务院办公厅发文整理），
> 节日当天来自 `lunardate`（农历）与 `cnlunar`（节气）。
> 要补年份 / 改日期，改数据源后重跑脚本；没有发文数据的年份
> 不出放假安排，这是「不放推未来年份」的刻意裁决。

| 日期 | 名称 | 类型 |
|---|---|---|
"""


def render(year: int, rows: list[Row]) -> str:
    body = "\n".join(row.render() for row in rows)
    return DOC_COMMENT.format(year=year) + (body + "\n" if body else "")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--write", action="store_true", help="写盘（默认只干跑）")
    parser.add_argument("--years", nargs="*", type=int, default=None, help="覆盖默认年份")
    args = parser.parse_args()

    cc_constants, lunar_date_cls, cnlunar_cls = load_dataset()
    years = args.years or list(DEFAULT_YEARS)

    for year in years:
        rows = rows_for_year(year, cc_constants, lunar_date_cls, cnlunar_cls)
        text = render(year, rows)
        path = os.path.join(OUT_DIR, f"{year}.md")
        current = None
        if os.path.exists(path):
            with open(path, encoding="utf-8") as f:
                current = f.read()
        if current == text:
            print(f"{year}.md：无变化（{len(rows)} 行）")
            continue
        if args.write:
            with open(path, "w", encoding="utf-8", newline="\n") as f:
                f.write(text)
            print(f"{year}.md：已写入（{len(rows)} 行）")
        else:
            print(f"{year}.md：与磁盘不一致，将要写入（{len(rows)} 行）")


if __name__ == "__main__":
    main()
