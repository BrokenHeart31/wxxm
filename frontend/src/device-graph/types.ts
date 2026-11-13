/**
 * 设备结构图谱的类型定义（`P6` / 6.4）。
 *
 * <p>第一版**不进数据库**：图谱是"静态版本化资源 + 代码配置"。
 * 理由（任务书 6.4 明确要求先论证）：部件集合与 SVG 坐标必须一起版本化，
 * 改一个坐标就要改资源；把它拆成表会让"代码里的坐标"和"库里的部件"出现两个真相源。
 * 只有出现"运营需要在后台增删部件/换图"的真实需求时，才值得引入 V18 数据模型。
 *
 * <p>稳定 ID 契约：`componentId` 一经发布不得改名（历史诊断草稿、检索标签会引用它）；
 * 新增部件只能追加。`resourceVersion` 变化表示图形资源变了，但 ID 语义不变。
 */

/**
 * 设备形态。
 *
 * <p>本项目的主营业务是**平板维修**，所以 `TABLET` 是一等公民，不是"顺便支持"；
 * 手机与笔记本保留，是因为门店会接到零星这类机器，但它们的结构图排在平板之后。
 */
export type DeviceType = "TABLET" | "PHONE" | "LAPTOP";

/** 热点形状：一律用多边形表达（矩形是四点多边形），保证缩放时与底图同一坐标系。 */
export interface Hotspot {
  /** 同一部件可有多个热点（例如手机的音量键与电源键同属"按键"）。 */
  id: string;
  /** SVG viewBox 坐标系内的点串：`x1,y1 x2,y2 ...`。 */
  points: string;
  /** 提示框锚点（viewBox 坐标）。 */
  labelAt: { x: number; y: number };
}

/** 一个部件（设备结构图上可点击的语义单元）。 */
export interface DeviceComponent {
  /** 稳定 ID（跨资源版本不变）。 */
  id: string;
  name: string;
  /** 一句话说明"这是什么、坏了会怎样"（技师看的，不是营销文案）。 */
  description: string;
  /** 检索标签：点击部件后自动带入知识检索的候选方向（不代表已确认故障）。 */
  knowledgeTags: string[];
  /** 故障类别（用于筛选与统计，不参与判定）。 */
  faultCategories: string[];
  /** 该部件可出现的视图（第一版每个部件只属于一个视图）。 */
  viewId: string;
  hotspots: Hotspot[];
}

/** 一个视图 = 一张 SVG + 该图上可点击的部件。 */
export interface DeviceView {
  viewId: string;
  /** 视图名（如"正面""内部结构"）。 */
  label: string;
  /** 资源标识（与文件名同源，便于审计"这张图是哪一版"）。 */
  resourceId: string;
  /** 资源版本：图形改动必须 +1。 */
  resourceVersion: string;
  /** 与 SVG 的 viewBox 完全一致；热点坐标依赖它，不一致就会错位。 */
  viewBox: string;
  /** 图注（这张图看到的是什么）。 */
  caption: string;
  components: DeviceComponent[];
}

/** 型号族：一类结构相同（或足够相似）的设备共用一套图。 */
export interface DeviceModelFamily {
  modelFamily: string;
  deviceType: DeviceType;
  label: string;
  /** 型号匹配片段（小写、包含即命中）。刻意不写正则：运营可读、可审计。 */
  modelPatterns: string[];
  /** 品牌兜底匹配（型号无法识别时的第二道判断）。 */
  brandPatterns: string[];
  /** 匹配说明（页面显示"为什么给你看这张图"）。 */
  matchNote: string;
  views: DeviceView[];
}

/** 匹配结果。 */
export interface DeviceGraphMatch {
  family: DeviceModelFamily;
  /** 命中的模式（用于解释匹配依据）。 */
  matchedOn: string;
  /** 默认视图。 */
  defaultViewId: string;
}
