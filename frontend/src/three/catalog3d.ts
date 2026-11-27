/**
 * 3D 部件的业务语义（右侧面板与热点读这一份）。
 *
 * <p>内容纪律：只写"拆装/诊断常识"，不写具体机型的螺丝规格与力矩；不承诺修复率。
 * 每条故障与检查项都对应技师可执行的观察动作，避免"AI 式空话"。
 */
import type { DeviceKind } from "./types";

export const laptopAssetCredit = {
  source: "https://github.com/FrameworkComputer/Framework-Laptop-13/tree/9680262347b80efe2314673bf1f26eb955165fca",
  license: "https://creativecommons.org/licenses/by/4.0/",
};

export interface PartInfo {
  id: string;
  name: string;
  /** 一句话：这是什么。 */
  summary: string;
  /** 结构/作用：技师判断关联故障时用。 */
  role: string;
  /** 常见故障表现（不是结论，需检测确认）。 */
  faults: string[];
  /** 拆检注意（安全/防静电/断电等）。 */
  cautions: string[];
  /** 常关联的配件类别（用于库存/报价提示，不下单）。 */
  relatedParts: string[];
  /** 知识库检索标签。 */
  tags: string[];
}

const COMMON_ESD = "先断电并做防静电处理；拆下的螺丝按位记录，避免长度混用顶伤主板。";

export const PART_INFO: Record<string, PartInfo> = {
  /* ------------------------------- 笔记本 ------------------------------- */
  "laptop-display": {
    id: "laptop-display",
    name: "屏幕总成（A/B 面）",
    summary: "由外壳（A 面）、显示面板与排线组成的整体。",
    role: "显示与摄像头载体；排线经转轴进入主板，转轴受力会牵动排线。",
    faults: ["花屏/竖线", "背光不亮", "开合角度变化时闪屏", "摄像头不识别"],
    cautions: ["面板易碎，拆 B 面从转轴侧起撬", "排线接口为翻盖式，先抬锁扣再拔", COMMON_ESD],
    relatedParts: ["屏幕总成", "屏线", "摄像头模组"],
    tags: ["屏幕", "花屏", "闪屏", "屏线", "背光"]
  },
  webcam: {
    id: "webcam",
    name: "摄像头与麦克风",
    summary: "位于屏幕顶部边框的成像与拾音组件。",
    role: "经屏线与主板连接；部分机型带物理遮挡开关。",
    faults: ["相机黑屏", "画面偏色", "会议软件无麦克风", "遮挡开关卡滞"],
    cautions: ["先确认系统权限与驱动，再拆屏", "排线极细，禁止拉拽线身"],
    relatedParts: ["摄像头模组", "屏线"],
    tags: ["摄像头", "麦克风", "黑屏", "权限"]
  },
  keyboard: {
    id: "keyboard",
    name: "键盘",
    summary: "键帽、剪刀脚与薄膜/背光层的组合。",
    role: "输入；进液后腐蚀往往从薄膜层开始，表面晾干不代表可继续使用。",
    faults: ["单键/整列失灵", "连击", "背光不亮", "键帽卡滞"],
    cautions: ["进液机必须先断电、拆电池，禁止通电试机", "键帽卡扣脆，使用塑料撬片", COMMON_ESD],
    relatedParts: ["键盘总成", "键盘排线", "C 面"],
    tags: ["键盘", "连击", "失灵", "进液", "背光"]
  },
  trackpad: {
    id: "trackpad",
    name: "触控板",
    summary: "玻璃盖板、触控板与按压反馈结构。",
    role: "经软排线接主板；鼓包电池会从下方顶住触控板导致按压异常。",
    faults: ["光标漂移", "按压无反馈", "点击失灵", "触控板翘起"],
    cautions: ["触控板翘起先查电池鼓包，不要只调螺丝", "排线锁扣方向因机型而异"],
    relatedParts: ["触控板", "触控板排线", "电池"],
    tags: ["触控板", "漂移", "按压", "鼓包"]
  },
  "power-button": {
    id: "power-button",
    name: "电源键",
    summary: "按键帽与微动/指纹模组。",
    role: "部分机型集成指纹，更换后需重新配对。",
    faults: ["按键无响应", "回弹无力", "指纹无法录入"],
    cautions: ["带指纹的机型更换后必须走配对流程", "不要用金属工具直压微动"],
    relatedParts: ["电源键", "指纹模组"],
    tags: ["电源键", "指纹", "开机"]
  },
  "io-ports": {
    id: "io-ports",
    name: "接口区域",
    summary: "USB-C / HDMI / 音频等接口与固定支架。",
    role: "多数接口直接焊在主板上，外力插入会造成焊盘开裂。",
    faults: ["接触不良", "单面插才识别", "接口松动", "音频口单声道"],
    cautions: ["先内窥镜检查焊盘，再决定是否换主板", "接口补焊需要预热与助焊剂"],
    relatedParts: ["接口座", "主板"],
    tags: ["接口", "USB", "接触不良", "焊盘"]
  },
  "laptop-mainboard": {
    id: "laptop-mainboard",
    name: "主板",
    summary: "CPU/GPU、供电、内存与接口的承载板。",
    role: "整机电气中心；进水、短路与供电异常最终都在这里体现。",
    faults: ["不上电", "上电无显示", "随机断电", "发热异常", "USB/视频输出失效"],
    cautions: ["先测公共点对地阻值，再上电", "禁止在未确认短路点时反复上电", COMMON_ESD],
    relatedParts: ["主板", "供电芯片", "接口座"],
    tags: ["主板", "不上电", "短路", "供电", "进水"]
  },
  heatsink: {
    id: "heatsink",
    name: "散热模组（热管 + 均热板）",
    summary: "热管、均热板与散热鳍片的组合。",
    role: "把 CPU/GPU 热量导到鳍片，由风扇吹出；硅脂老化与鳍片积灰是高温的常见原因。",
    faults: ["满载降频", "风扇狂转但出风不热", "局部烫手", "温度墙导致卡顿"],
    cautions: ["拆散热前先跑一次温度基线，留对比", "热管压扁即失效，不可强行校正", "硅脂只需薄层"],
    relatedParts: ["散热模组", "导热硅脂", "风扇"],
    tags: ["散热", "高温", "降频", "硅脂", "积灰"]
  },
  "fan-left": {
    id: "fan-left",
    name: "左侧风扇",
    summary: "离心风扇与外壳。",
    role: "与右侧风扇共同建立风道；单侧失效会导致一侧持续高温。",
    faults: ["异响", "不转", "转速异常", "轴承磨损"],
    cautions: ["先清灰再判断是否换件", "扇叶脆，禁止用高压气直吹", "更换后确认风道方向"],
    relatedParts: ["风扇", "散热模组"],
    tags: ["风扇", "异响", "不转", "清灰"]
  },
  "fan-right": {
    id: "fan-right",
    name: "右侧风扇",
    summary: "离心风扇与外壳。",
    role: "与左侧风扇共同建立风道；异物卡住会触发过流保护。",
    faults: ["异响", "不转", "转速异常", "风量不足"],
    cautions: ["检查是否有排线压入扇叶", "更换后跑满载温度对比"],
    relatedParts: ["风扇", "散热模组"],
    tags: ["风扇", "异响", "风道"]
  },
  ssd: {
    id: "ssd",
    name: "固态硬盘（M.2）",
    summary: "M.2 固态硬盘与固定螺丝/散热片。",
    role: "系统盘；掉盘会造成随机蓝屏或无法引导。",
    faults: ["无法识别", "随机掉盘", "写入掉速", "开机卡 LOGO"],
    cautions: ["先备份再测试，禁止在掉盘状态反复写入", "固定螺丝不要拧到底再压硬盘"],
    relatedParts: ["固态硬盘", "导热垫"],
    tags: ["硬盘", "SSD", "掉盘", "蓝屏", "引导"]
  },
  memory: {
    id: "memory",
    name: "内存插槽",
    summary: "SO-DIMM 插槽与内存条。",
    role: "内存接触不良是「开机无显示 / 随机重启」的常见原因。",
    faults: ["开机无显示", "随机重启", "容量识别不全", "蓝屏"],
    cautions: ["先单条/换槽交叉测试", "金手指用橡皮轻擦，不用砂纸"],
    relatedParts: ["内存条"],
    tags: ["内存", "无显示", "重启", "蓝屏", "金手指"]
  },
  "laptop-battery": {
    id: "laptop-battery",
    name: "电池总成",
    summary: "多芯锂离子电池与保护板。",
    role: "鼓包会顶起触控板/底壳，属高危状态。",
    faults: ["续航骤降", "鼓包", "插电才开机", "电量跳变"],
    cautions: ["鼓包电池禁止继续充电与挤压，按危废处理", "拆卸时避免刺穿电芯", "更换后做一次完整充放校准"],
    relatedParts: ["电池", "电池胶"],
    tags: ["电池", "鼓包", "续航", "断电"]
  },
  "laptop-speakers": {
    id: "laptop-speakers",
    name: "扬声器",
    summary: "左右声道扬声器单元。",
    role: "进液后音圈腐蚀会造成破音；软件音效设置也会造成「单声道」假象。",
    faults: ["单边无声", "破音", "杂音", "音量偏小"],
    cautions: ["先排除系统声道设置与驱动", "扬声器腔体有密封泡棉，复位要贴合"],
    relatedParts: ["扬声器", "扬声器排线"],
    tags: ["扬声器", "破音", "单声道", "进液"]
  },
  "chassis-bottom": {
    id: "chassis-bottom",
    name: "底壳（D 面）",
    summary: "底盖、脚垫与进风开孔。",
    role: "既是结构件也是风道的一部分；变形会压迫风扇。",
    faults: ["变形合缝", "脚垫脱落", "进风受阻", "螺丝柱断裂"],
    cautions: ["螺丝柱断裂可用结构胶修复，但需等完全固化再装机", "脚垫缺失会改变进风高度"],
    relatedParts: ["底壳", "脚垫", "螺丝"],
    tags: ["底壳", "变形", "脚垫", "风道"]
  },

  /* -------------------------------- 手机 -------------------------------- */
  display: {
    id: "display",
    name: "显示屏总成",
    summary: "玻璃盖板、触控层与 OLED/LCD 面板的贴合体。",
    role: "显示与触控；排线经中框下方连接主板，摔碰后常见局部失灵。",
    faults: ["花屏/绿线", "黑屏但有声音", "触控漂移", "局部触控失效"],
    cautions: ["加热分离注意温度均匀，避免伤及电池", "拆屏前先断开电池排线", COMMON_ESD],
    relatedParts: ["屏幕总成", "屏幕胶", "排线"],
    tags: ["屏幕", "花屏", "绿线", "触控", "黑屏"]
  },
  "front-camera": {
    id: "front-camera",
    name: "前置摄像头",
    summary: "前摄、环境光与距离传感器组件。",
    role: "通话熄屏依赖距离传感器；贴膜遮挡会造成「通话黑屏」假故障。",
    faults: ["自拍黑屏", "对焦失败", "通话不熄屏", "人脸识别失败"],
    cautions: ["先清洁听筒区域并确认贴膜", "模组与主板配对信息因机型而异"],
    relatedParts: ["前置摄像头", "感光排线"],
    tags: ["前置摄像头", "自拍", "距离传感器", "人脸"]
  },
  buttons: {
    id: "buttons",
    name: "侧边按键",
    summary: "音量键、电源键与按键排线。",
    role: "进液后触点氧化会造成卡键或无响应。",
    faults: ["按键无响应", "卡键", "回弹无力", "误触"],
    cautions: ["拆按键排线前先断电", "更换后测试锁屏/音量/截屏组合键"],
    relatedParts: ["按键排线", "按键帽"],
    tags: ["按键", "电源键", "音量键", "卡键"]
  },
  speaker: {
    id: "speaker",
    name: "听筒与顶部发声",
    summary: "听筒单元与防尘网。",
    role: "通话无声常见于防尘网堵塞或听筒排线虚接。",
    faults: ["通话无声", "声音小", "杂音"],
    cautions: ["先清理防尘网再判断换件", "听筒与前置模组常共用排线"],
    relatedParts: ["听筒", "防尘网"],
    tags: ["听筒", "无声", "防尘网"]
  },
  mainboard: {
    id: "mainboard",
    name: "主板",
    summary: "SoC、射频、电源管理与屏蔽罩。",
    role: "进水机常见腐蚀点在屏蔽罩下方与接口附近。",
    faults: ["不开机", "无信号", "发热异常", "充电异常", "Wi-Fi 失效"],
    cautions: ["先拆屏蔽罩观察腐蚀，再决定是否超声清洗", "清洗后必须彻底干燥再上电", COMMON_ESD],
    relatedParts: ["主板", "屏蔽罩", "电源管理芯片"],
    tags: ["主板", "不开机", "无信号", "进水", "腐蚀"]
  },
  "rear-camera": {
    id: "rear-camera",
    name: "后置摄像头模组",
    summary: "多摄模组、闪光灯与防抖结构。",
    role: "摔碰会造成对焦马达异响或防抖失效。",
    faults: ["拍照黑屏", "对焦异响", "画面抖动", "镜头进灰"],
    cautions: ["镜头玻璃不可干擦，先用气吹", "更换后测试各焦段与闪光灯"],
    relatedParts: ["后置摄像头", "镜头玻璃"],
    tags: ["后置摄像头", "对焦", "抖动", "进灰"]
  },
  battery: {
    id: "battery",
    name: "电池总成",
    summary: "电芯与 BMS 保护板。",
    role: "鼓包属高危；第三方电池可能触发健康度提示。",
    faults: ["掉电快", "自动关机", "鼓包", "充电到 80% 停止"],
    cautions: ["鼓包电池禁止继续使用与充电", "拆卸避免刺穿，废弃按危废处理", "更换后校准电量计"],
    relatedParts: ["电池", "电池胶", "尾插排线"],
    tags: ["电池", "鼓包", "续航", "自动关机"]
  },
  "charging-port": {
    id: "charging-port",
    name: "充电接口（尾插）",
    summary: "USB-C/Lightning 接口与尾插排线。",
    role: "接口氧化、异物与尾插排线折断都会表现为「充电慢 / 不充电」。",
    faults: ["不充电", "充电慢", "接触不良", "耳机无声"],
    cautions: ["先用放大镜清出绒毛异物，再判断换件", "尾插排线常与麦克风共板"],
    relatedParts: ["尾插排线", "接口座"],
    tags: ["充电", "尾插", "接触不良", "接口"]
  },
  "speaker-module": {
    id: "speaker-module",
    name: "扬声器模块",
    summary: "底部外放扬声器与音腔。",
    role: "进液后音圈腐蚀会造成破音；音腔密封不良会明显减小音量。",
    faults: ["外放无声", "破音", "杂音", "音量小"],
    cautions: ["复位时确保音腔泡棉贴合", "先排除系统音量与蓝牙占用"],
    relatedParts: ["扬声器", "音腔泡棉"],
    tags: ["扬声器", "外放", "破音", "进液"]
  },
  haptic: {
    id: "haptic",
    name: "振动马达",
    summary: "线性马达与固定支架。",
    role: "摔碰会导致马达偏心或排线虚接。",
    faults: ["不振动", "振动异响", "振感变弱"],
    cautions: ["先排除系统触感设置", "固定螺丝过紧会改变振感"],
    relatedParts: ["振动马达", "马达排线"],
    tags: ["振动", "马达", "异响"]
  },
  "chassis-middle": {
    id: "chassis-middle",
    name: "中框与后盖",
    summary: "结构中框、后盖玻璃与密封胶。",
    role: "中框变形会造成屏幕翘起与防尘防水失效。",
    faults: ["后盖翘起", "中框变形", "缝隙进灰", "信号异常"],
    cautions: ["拆后盖加热要均匀，避免伤及无线充电线圈", "更换密封胶后需保压"],
    relatedParts: ["中框", "后盖", "密封胶"],
    tags: ["中框", "后盖", "密封", "变形"]
  },
  "back-cover": {
    id: "back-cover",
    name: "后盖",
    summary: "与中框同材的背板，多数机型用卡扣 + 胶固定，是拆机的第一步。",
    role: "后盖本身很少单独损坏，但变形会顶到电池与主板，表现为后盖鼓起或按键手感异常。",
    faults: ["后盖鼓起", "变形", "缝隙不均", "掉漆"],
    cautions: ["加热分离时避开电池区域", "复装需重新打胶并保压"],
    relatedParts: ["中框", "电池", "无线充电线圈"],
    tags: ["后盖", "底壳", "拆机"]
  },
  "tablet-speakers": {
    id: "tablet-speakers",
    name: "四扬声器系统",
    summary: "平板常见的四角扬声器布局。",
    role: "横竖屏切换时声道会重排，单侧无声需先排除系统设置。",
    faults: ["单侧无声", "破音", "音量不平衡"],
    cautions: ["先做声道测试再拆机", "扬声器腔体与中框密封相关"],
    relatedParts: ["扬声器", "音腔"],
    tags: ["扬声器", "平板", "声道"]
  }
};

/** 部件清单（驱动左侧列表，不需创建 WebGL 场景）。 */
export interface PartIndexEntry {
  id: string;
  name: string;
  stage: number;
}

export const PART_INDEX: Record<DeviceKind, PartIndexEntry[]> = {
  LAPTOP: [
    { id: "laptop-display", name: "屏幕总成", stage: 1 },
    { id: "chassis-bottom", name: "底壳", stage: 1 },
    { id: "keyboard", name: "键盘", stage: 2 },
    { id: "trackpad", name: "触控板", stage: 2 },
    { id: "laptop-mainboard", name: "主板", stage: 3 },
    { id: "heatsink", name: "散热模组", stage: 3 },
    { id: "fan-left", name: "左风扇", stage: 3 },
    { id: "fan-right", name: "右风扇", stage: 3 },
    { id: "laptop-battery", name: "电池", stage: 3 },
    { id: "ssd", name: "固态硬盘", stage: 4 },
    { id: "memory", name: "内存", stage: 4 },
    { id: "laptop-speakers", name: "扬声器", stage: 4 },
    { id: "io-ports", name: "接口", stage: 4 },
    { id: "power-button", name: "电源键", stage: 4 },
    { id: "webcam", name: "摄像头", stage: 4 }
  ],
  PHONE: [
    { id: "display", name: "屏幕总成", stage: 1 },
    { id: "chassis-middle", name: "中框后盖", stage: 1 },
    { id: "rear-camera", name: "后置摄像头", stage: 2 },
    { id: "mainboard", name: "主板", stage: 3 },
    { id: "battery", name: "电池", stage: 3 },
    { id: "charging-port", name: "充电接口", stage: 4 },
    { id: "speaker-module", name: "扬声器", stage: 4 },
    { id: "haptic", name: "振动马达", stage: 4 },
    { id: "buttons", name: "侧边按键", stage: 4 },
    { id: "front-camera", name: "前置摄像头", stage: 4 },
    { id: "speaker", name: "听筒", stage: 4 }
  ],
  TABLET: [
    { id: "display", name: "屏幕总成", stage: 1 },
    { id: "chassis-middle", name: "中框", stage: 1 },
    { id: "back-cover", name: "后盖", stage: 1 },
    { id: "mainboard", name: "主板", stage: 3 },
    { id: "battery", name: "电池", stage: 3 },
    { id: "tablet-speakers", name: "四扬声器", stage: 4 },
    { id: "charging-port", name: "充电接口", stage: 4 },
    { id: "rear-camera", name: "后置摄像头", stage: 4 }
  ]
};

export function partInfo(partId: string): PartInfo | undefined {
  return PART_INFO[partId];
}

/**
 * 从设备类型 + 型号文本推断 3D 形态。
 *
 * <p>识别不了时按**平板**处理：本项目主营平板维修，落到手机的默认值会让技师
 * 在"明明送来的是平板"的单子上看到一台手机，比"暂时不确定"更容易误导。
 * 面板上会如实标注"按型号识别"，不假装精确。
 */
export function recognizeDeviceKind(model?: string | null): DeviceKind | null {
  const text = (model ?? "").toLowerCase();
  if (/ipad|tablet|平板|matepad|tab\s*[sa]\d|surface\s+(pro|go)|mi\s*pad|小米平板|xiaomi\s*pad/.test(text)) return "TABLET";
  if (/macbook|thinkpad|notebook|laptop|笔记本|book\s*(pro|air)|ideapad|framework\s*13/.test(text)) return "LAPTOP";
  if (/iphone|galaxy\s*[asz]\d|pixel|redmi|手机|fairphone|oneplus|小米\s*\d|huawei\s+(mate|pura|nova|p)\s*\d|oppo\s+find\s*x\d/.test(text)) return "PHONE";
  return null;
}

export function resolveDeviceKind(deviceType?: string | null, model?: string | null): DeviceKind {
  const type = (deviceType ?? "").toUpperCase();
  if (type.includes("TABLET") || type.includes("PAD")) {
    return "TABLET";
  }
  if (type.includes("LAPTOP") || type.includes("NOTEBOOK")) {
    return "LAPTOP";
  }
  if (type.includes("PHONE") || type.includes("MOBILE")) {
    return "PHONE";
  }
  return recognizeDeviceKind(model) ?? "TABLET";
}
