import phoneFrontUrl from "@/assets/device-graph/phone-front-v1.svg?url";
import phoneInnerUrl from "@/assets/device-graph/phone-inner-v1.svg?url";
import laptopTopUrl from "@/assets/device-graph/laptop-top-v1.svg?url";
import laptopInnerUrl from "@/assets/device-graph/laptop-inner-v1.svg?url";
import tabletFrontUrl from "@/assets/device-graph/tablet-front-v1.svg?url";
import tabletInnerUrl from "@/assets/device-graph/tablet-inner-v1.svg?url";
import type { DeviceGraphMatch, DeviceModelFamily, DeviceType } from "./types";

/**
 * 设备结构图谱（`P6` / 6.4）。
 *
 * <p>**为什么是"型号族"而不是"具体型号"**：本项目没有厂商授权的拆机图，
 * 伪造"iPhone 15 Pro 专属结构"既不真实也有版权风险（`ADR-0060` 明确禁止抓取厂商素材）。
 * 因此第一版按"结构足够相似"的族来组织：同一族内螺丝位置/排线走向可能不同，
 * 但部件位置与诊断思路一致。页面必须如实标注"通用结构图"，不能让技师以为是精确拆机图。
 *
 * <p>坐标纪律：热点与 SVG 共用同一 `viewBox`，缩放通过 SVG 自身完成，
 * 因此**不存在"图片缩放了但热点没跟上"的问题**（不是 CSS 绝对定位叠在 `<img>` 上）。
 */
export const DEVICE_FAMILIES: DeviceModelFamily[] = [
  {
    modelFamily: "TABLET-GENERIC",
    deviceType: "TABLET",
    label: "平板电脑 · 通用结构",
    modelPatterns: [
      "ipad", "tablet", "平板", "matepad", "mate pad", "magicpad", "honor pad",
      "mi pad", "mipad", "redmi pad", "galaxy tab", "tab s", "tab a", "surface pro", "surface go", "yoga tab"
    ],
    // 刻意留空：平板品牌（Apple/华为/小米/三星…）同时也做手机与笔记本，
    // 用品牌兜底会把 iPhone 认成平板。平板只按型号关键词命中（ipad/pad/tab/平板…）。
    brandPatterns: [],
    matchNote: "按机型名称命中的平板结构族（屏幕/电池/主板/四扬声器/充电接口布局通用）。主营机型默认走这一族。",
    views: [
      {
        viewId: "TABLET_FRONT",
        label: "正面",
        resourceId: "tablet-front",
        resourceVersion: "v1",
        viewBox: "0 0 640 480",
        caption: "正面视图：显示模组、前置摄像头、侧边按键、四扬声器与充电接口。",
        components: [
          {
            id: "display",
            name: "屏幕总成",
            description: "液晶/OLED 面板、触摸层与玻璃盖板贴合为一体，通过排线连到主板。故障表现为亮线、花屏、触控漂移、局部不亮。",
            knowledgeTags: ["屏幕", "平板屏幕", "花屏", "亮线", "触控失灵", "背光", "屏线"],
            faultCategories: ["DISPLAY", "TOUCH"],
            viewId: "TABLET_FRONT",
            hotspots: [
              { id: "tablet-panel", points: "60,76 580,76 580,404 60,404", labelAt: { x: 320, y: 240 } }
            ]
          },
          {
            id: "front-camera",
            name: "前置摄像头",
            description: "上边框内的前置摄像头与环境光传感器。故障表现为视频通话黑屏、画面发白、自动亮度失灵。",
            knowledgeTags: ["前置摄像头", "视频", "黑屏", "自动亮度", "传感器"],
            faultCategories: ["CAMERA"],
            viewId: "TABLET_FRONT",
            hotspots: [
              { id: "tablet-front-cam", points: "306,54 336,54 336,80 306,80", labelAt: { x: 321, y: 44 } }
            ]
          },
          {
            id: "buttons",
            name: "侧边按键",
            description: "电源键与音量键，通过侧边排线接入主板。故障表现为按键无回弹、连击、无法唤醒。",
            knowledgeTags: ["电源键", "音量键", "按键失灵", "无法开机"],
            faultCategories: ["INPUT", "POWER"],
            viewId: "TABLET_FRONT",
            hotspots: [
              { id: "tablet-power", points: "586,146 600,146 600,200 586,200", labelAt: { x: 610, y: 173 } },
              { id: "tablet-volume", points: "586,204 600,204 600,278 586,278", labelAt: { x: 610, y: 241 } }
            ]
          },
          {
            id: "speaker",
            name: "扬声器开孔",
            description: "底边四组扬声器开孔，内部对应四个发声单元。故障表现为单侧无声、破音、外放闷。",
            knowledgeTags: ["扬声器", "外放", "无声", "破音"],
            faultCategories: ["AUDIO"],
            viewId: "TABLET_FRONT",
            hotspots: [
              { id: "tablet-speaker-grille", points: "188,392 452,392 452,416 188,416", labelAt: { x: 320, y: 428 } }
            ]
          },
          {
            id: "charging-port",
            name: "充电接口",
            description: "USB-C 接口，承担充电与数据传输。故障表现为插不紧、只能一个方向充、充电时断时续。",
            knowledgeTags: ["充电", "不充电", "USB-C", "接口松动", "尾插"],
            faultCategories: ["CHARGING", "POWER"],
            viewId: "TABLET_FRONT",
            hotspots: [
              { id: "tablet-usb", points: "296,404 344,404 344,426 296,426", labelAt: { x: 320, y: 440 } }
            ]
          }
        ]
      },
      {
        viewId: "TABLET_INNER",
        label: "内部结构",
        resourceId: "tablet-inner",
        resourceVersion: "v1",
        viewBox: "0 0 640 480",
        caption: "内部视图（后盖已移除）：电池、主板、后置摄像头、四扬声器音腔与充电排线。",
        components: [
          {
            id: "chassis-middle",
            name: "中框后盖",
            description: "一体式金属中框，承载屏幕与主板并参与散热。变形会导致屏幕受力发黄、进水后腐蚀。",
            knowledgeTags: ["中框", "后盖", "变形", "进水", "散热"],
            faultCategories: ["THERMAL"],
            viewId: "TABLET_INNER",
            hotspots: [
              { id: "tablet-frame", points: "58,64 582,64 582,86 58,86", labelAt: { x: 150, y: 56 } }
            ]
          },
          {
            id: "battery",
            name: "电池",
            description: "双电芯锂聚合物电池，通过排线接主板。故障表现为续航骤降、充不满、鼓包顶起屏幕。",
            knowledgeTags: ["电池", "续航", "耗电快", "鼓包", "充不满"],
            faultCategories: ["POWER"],
            viewId: "TABLET_INNER",
            hotspots: [
              { id: "tablet-battery", points: "72,128 372,128 372,364 72,364", labelAt: { x: 222, y: 246 } }
            ]
          },
          {
            id: "mainboard",
            name: "主板",
            description: "集成 SoC、内存、存储与电源管理。故障表现为不开机、反复重启、发热异常、无 Wi-Fi。",
            knowledgeTags: ["主板", "不开机", "重启", "发热", "Wi-Fi", "不充电"],
            faultCategories: ["POWER", "NETWORK", "STORAGE"],
            viewId: "TABLET_INNER",
            hotspots: [
              { id: "tablet-board", points: "392,86 564,86 564,290 392,290", labelAt: { x: 478, y: 188 } }
            ]
          },
          {
            id: "rear-camera",
            name: "后置摄像头",
            description: "后置摄像头模组，含镜头与防抖结构。故障表现为拍照模糊、对焦失败、镜头内有灰。",
            knowledgeTags: ["后置摄像头", "拍照模糊", "对焦", "镜头进灰"],
            faultCategories: ["CAMERA"],
            viewId: "TABLET_INNER",
            hotspots: [
              { id: "tablet-rear-cam", points: "470,308 562,308 562,394 470,394", labelAt: { x: 516, y: 404 } }
            ]
          },
          {
            id: "tablet-speakers",
            name: "四扬声器音腔",
            description: "左右各两组发声单元与音腔。故障表现为单侧无声、外放破音、通话对方听不到。",
            knowledgeTags: ["扬声器", "音腔", "无声", "破音", "通话"],
            faultCategories: ["AUDIO"],
            viewId: "TABLET_INNER",
            hotspots: [
              { id: "tablet-spk-left", points: "66,382 266,382 266,404 66,404", labelAt: { x: 166, y: 372 } },
              { id: "tablet-spk-right", points: "374,382 574,382 574,404 374,404", labelAt: { x: 474, y: 372 } }
            ]
          },
          {
            id: "charging-port",
            name: "充电接口排线",
            description: "USB-C 尾插与排线，可单独更换。故障表现为不充电、接触不良、数据传输中断。",
            knowledgeTags: ["充电", "尾插", "不充电", "接触不良"],
            faultCategories: ["CHARGING"],
            viewId: "TABLET_INNER",
            hotspots: [
              { id: "tablet-tail", points: "296,394 356,394 356,420 296,420", labelAt: { x: 326, y: 434 } }
            ]
          }
        ]
      }
    ]
  },
  {
    modelFamily: "PHONE-GENERIC",
    deviceType: "PHONE",
    label: "智能手机 · 通用结构",
    modelPatterns: [
      "iphone", "mate", "xiaomi", "redmi", "oppo", "vivo", "honor", "galaxy",
      "pixel", "find x", "oneplus", "realme", "meizu", "努比亚", "魅族", "荣耀", "小米", "华为"
    ],
    brandPatterns: ["apple", "huawei", "xiaomi", "oppo", "vivo", "honor", "samsung", "google", "oneplus", "meizu", "realme"],
    matchNote: "按机型名称命中的智能手机结构族（屏幕/电池/主板/摄像头/充电接口布局通用）。",
    views: [
      {
        viewId: "PHONE_FRONT",
        label: "正面",
        resourceId: "phone-front",
        resourceVersion: "v1",
        viewBox: "0 0 640 480",
        caption: "正面视图：显示模组、前置摄像头、侧边按键、发声结构。",
        components: [
          {
            id: "display",
            name: "显示屏总成",
            description: "OLED 显示模组与玻璃盖板。负责显示与触控，摔碰后常见花屏、黑屏、局部失灵或触控漂移。",
            knowledgeTags: ["屏幕", "显示屏", "花屏", "黑屏", "闪屏", "触控失灵", "OLED", "排线"],
            faultCategories: ["DISPLAY", "TOUCH"],
            viewId: "PHONE_FRONT",
            hotspots: [
              { id: "display-area", points: "236,48 404,48 404,432 236,432", labelAt: { x: 320, y: 250 } }
            ]
          },
          {
            id: "front-camera",
            name: "前置摄像头",
            description: "位于顶部灵动岛/挖孔内，含环境光与距离传感器。故障表现为自拍黑屏、对焦失败、通话时屏幕不熄。",
            knowledgeTags: ["前置摄像头", "自拍", "对焦", "传感器", "通话黑屏"],
            faultCategories: ["CAMERA"],
            viewId: "PHONE_FRONT",
            hotspots: [
              { id: "front-camera-island", points: "292,52 348,52 348,72 292,72", labelAt: { x: 320, y: 62 } }
            ]
          },
          {
            id: "buttons",
            name: "侧边按键",
            description: "音量键、电源键（部分机型集成指纹）。进液或摔碰后常见卡键、回弹无力、按键无响应。",
            knowledgeTags: ["按键", "电源键", "音量键", "卡键", "失灵", "指纹"],
            faultCategories: ["INPUT"],
            viewId: "PHONE_FRONT",
            hotspots: [
              { id: "buttons-left", points: "208,112 222,112 222,220 208,220", labelAt: { x: 214, y: 166 } },
              { id: "buttons-right", points: "418,124 432,124 432,242 418,242", labelAt: { x: 426, y: 183 } }
            ]
          },
          {
            id: "speaker",
            name: "发声结构（听筒 + 扬声器）",
            description: "顶部听筒与底部扬声器开孔。故障表现为通话无声、外放破音、进水后杂音。",
            knowledgeTags: ["扬声器", "听筒", "无声", "杂音", "破音", "进水"],
            faultCategories: ["AUDIO"],
            viewId: "PHONE_FRONT",
            hotspots: [
              { id: "speaker-bottom", points: "264,436 378,436 378,452 264,452", labelAt: { x: 320, y: 444 } },
              { id: "speaker-earpiece", points: "300,30 340,30 340,40 300,40", labelAt: { x: 320, y: 36 } }
            ]
          }
        ]
      },
      {
        viewId: "PHONE_INNER",
        label: "内部结构",
        resourceId: "phone-inner",
        resourceVersion: "v1",
        viewBox: "0 0 640 480",
        caption: "后盖拆除后的内部视图：电池、主板、后置摄像头、充电接口、扬声器、振动马达。",
        components: [
          {
            id: "mainboard",
            name: "主板",
            description: "SoC、射频、电源管理与屏蔽罩所在。进水/摔碰后常见不开机、无信号、发热异常；维修需先断电并防静电。",
            knowledgeTags: ["主板", "不开机", "无信号", "进水", "短路", "电源管理", "SoC"],
            faultCategories: ["POWER", "NETWORK"],
            viewId: "PHONE_INNER",
            hotspots: [
              { id: "mainboard-l", points: "238,54 402,54 402,136 338,136 338,190 238,190", labelAt: { x: 320, y: 92 } }
            ]
          },
          {
            id: "rear-camera",
            name: "后置摄像头模组",
            description: "多摄模组与闪光灯。故障表现为拍照黑屏、画面抖动、对焦异响、镜头进灰。",
            knowledgeTags: ["后置摄像头", "拍照", "对焦", "抖动", "进灰", "闪光灯"],
            faultCategories: ["CAMERA"],
            viewId: "PHONE_INNER",
            hotspots: [
              { id: "rear-camera-module", points: "246,58 316,58 316,128 246,128", labelAt: { x: 281, y: 93 } }
            ]
          },
          {
            id: "battery",
            name: "电池总成",
            description: "双电芯锂离子电池与 BMS 保护板。鼓包属高危（禁止继续充电），掉电快/自动关机常与电池健康度或排线接触有关。",
            knowledgeTags: ["电池", "掉电", "续航", "鼓包", "自动关机", "电池健康", "充电"],
            faultCategories: ["POWER", "CHARGING"],
            viewId: "PHONE_INNER",
            hotspots: [
              { id: "battery-pack", points: "240,192 400,192 400,392 240,392", labelAt: { x: 320, y: 300 } }
            ]
          },
          {
            id: "charging-port",
            name: "充电接口（尾插）",
            description: "USB-C 接口与尾插排线。故障表现为不充电、需晃线、接触不良、进水腐蚀；更换后需验证快充与数据传输。",
            knowledgeTags: ["充电接口", "尾插", "不充电", "接触不良", "USB-C", "快充", "进水"],
            faultCategories: ["CHARGING"],
            viewId: "PHONE_INNER",
            hotspots: [
              { id: "usb-c-port", points: "294,418 346,418 346,444 294,444", labelAt: { x: 320, y: 432 } }
            ]
          },
          {
            id: "speaker-module",
            name: "扬声器模块",
            description: "底部扬声器与音腔。进水或异物会导致外放闷响、破音；更换时注意防水胶复位。",
            knowledgeTags: ["扬声器", "音腔", "外放", "破音", "闷响", "防水胶"],
            faultCategories: ["AUDIO"],
            viewId: "PHONE_INNER",
            hotspots: [
              { id: "speaker-box", points: "348,400 400,400 400,442 348,442", labelAt: { x: 374, y: 421 } }
            ]
          },
          {
            id: "haptic",
            name: "振动马达",
            description: "线性马达。故障表现为不振动、振动异响或持续震动；需确认排线扣合与系统设置。",
            knowledgeTags: ["振动马达", "线性马达", "不振动", "异响", "排线"],
            faultCategories: ["INPUT"],
            viewId: "PHONE_INNER",
            hotspots: [
              { id: "haptic-motor", points: "242,400 282,400 282,432 242,432", labelAt: { x: 262, y: 416 } }
            ]
          }
        ]
      }
    ]
  },
  {
    modelFamily: "LAPTOP-GENERIC",
    deviceType: "LAPTOP",
    label: "笔记本电脑 · 通用结构",
    modelPatterns: [
      "macbook", "thinkpad", "xps", "laptop", "matebook", "legion", "ideapad", "yoga",
      "rog", "zenbook", "笔记本", "mac book", "think book", "thinkbook"
    ],
    brandPatterns: ["apple", "lenovo", "dell", "hp", "asus", "acer", "msi", "microsoft", "huawei", "xiaomi"],
    matchNote: "按机型名称命中的笔记本结构族（屏幕/键盘/电池/主板/双风扇散热布局通用）。",
    views: [
      {
        viewId: "LAPTOP_TOP",
        label: "展开正面",
        resourceId: "laptop-top",
        resourceVersion: "v1",
        viewBox: "0 0 640 480",
        caption: "展开视图：显示模组、键盘、触控板、电源键、左右接口区域。",
        components: [
          {
            id: "laptop-display",
            name: "屏幕总成",
            description: "液晶/OLED 面板、背光与排线（经转轴进入主板）。故障表现为花屏、亮线、闪屏、无背光。",
            knowledgeTags: ["屏幕", "笔记本屏幕", "花屏", "亮线", "闪屏", "背光", "屏线"],
            faultCategories: ["DISPLAY"],
            viewId: "LAPTOP_TOP",
            hotspots: [
              { id: "laptop-panel", points: "150,24 490,24 490,224 150,224", labelAt: { x: 320, y: 124 } }
            ]
          },
          {
            id: "webcam",
            name: "摄像头与麦克风",
            description: "顶部边框内的摄像头与麦克风阵列。故障表现为视频黑屏、对方听不到、隐私开关卡住。",
            knowledgeTags: ["摄像头", "麦克风", "视频", "黑屏", "隐私开关"],
            faultCategories: ["CAMERA", "AUDIO"],
            viewId: "LAPTOP_TOP",
            hotspots: [
              { id: "laptop-webcam", points: "312,28 328,28 328,40 312,40", labelAt: { x: 320, y: 34 } }
            ]
          },
          {
            id: "keyboard",
            name: "键盘",
            description: "键帽、剪刀脚与薄膜电路。进液是最常见故障（先断电倒置，不要反复开机）；单键失灵多为薄膜/排线问题。",
            knowledgeTags: ["键盘", "按键失灵", "进液", "键帽", "薄膜电路", "排线"],
            faultCategories: ["INPUT"],
            viewId: "LAPTOP_TOP",
            hotspots: [
              { id: "laptop-keys", points: "134,258 506,258 506,378 134,378", labelAt: { x: 320, y: 318 } }
            ]
          },
          {
            id: "trackpad",
            name: "触控板",
            description: "触控板与按压结构。故障表现为光标漂移、点击无反馈、按压异响；需先排除驱动与掌压设置。",
            knowledgeTags: ["触控板", "触摸板", "光标漂移", "点击", "驱动"],
            faultCategories: ["INPUT"],
            viewId: "LAPTOP_TOP",
            hotspots: [
              { id: "laptop-trackpad", points: "264,380 376,380 376,436 264,436", labelAt: { x: 320, y: 408 } }
            ]
          },
          {
            id: "power-button",
            name: "电源键",
            description: "电源键（部分机型集成指纹）。故障表现为按不亮、需长按、指纹识别失败。",
            knowledgeTags: ["电源键", "开机", "指纹", "按键"],
            faultCategories: ["POWER", "INPUT"],
            viewId: "LAPTOP_TOP",
            hotspots: [
              { id: "laptop-power", points: "488,245 512,245 512,269 488,269", labelAt: { x: 500, y: 257 } }
            ]
          },
          {
            id: "io-ports",
            name: "接口区域",
            description: "左右两侧的 USB-C / USB-A / HDMI / 音频 / 读卡器。故障表现为单口不识别、松动、供电不足。",
            knowledgeTags: ["接口", "USB", "HDMI", "耳机孔", "读卡器", "不识别", "松动"],
            faultCategories: ["CONNECTIVITY"],
            viewId: "LAPTOP_TOP",
            hotspots: [
              { id: "ports-left", points: "106,290 122,290 122,354 106,354", labelAt: { x: 114, y: 322 } },
              { id: "ports-right", points: "516,290 532,290 532,356 516,356", labelAt: { x: 524, y: 323 } }
            ]
          }
        ]
      },
      {
        viewId: "LAPTOP_INNER",
        label: "内部结构",
        resourceId: "laptop-inner",
        resourceVersion: "v1",
        viewBox: "0 0 640 480",
        caption: "底盖拆除后的内部视图：电池、主板、双风扇、散热模组、固态硬盘、内存、扬声器。",
        components: [
          {
            id: "laptop-mainboard",
            name: "主板",
            description: "CPU/GPU、供电与接口控制所在。进水/过热后常见不开机、掉电、接口整组失效；拆装需先断电池。",
            knowledgeTags: ["主板", "不开机", "掉电", "进水", "供电", "接口失效"],
            faultCategories: ["POWER", "CONNECTIVITY"],
            viewId: "LAPTOP_INNER",
            hotspots: [
              { id: "laptop-pcb", points: "114,70 526,70 526,226 114,226", labelAt: { x: 170, y: 88 } }
            ]
          },
          {
            id: "heatsink",
            name: "散热模组（热管 + 均热板）",
            description: "CPU/GPU 均热板、热管与鳍片。积灰/硅脂老化会导致高温降频、风扇狂转；拆装后必须重新涂布硅脂。",
            knowledgeTags: ["散热模组", "热管", "均热板", "过热", "降频", "硅脂", "清灰"],
            faultCategories: ["THERMAL"],
            viewId: "LAPTOP_INNER",
            hotspots: [
              { id: "heat-pipes", points: "204,106 436,106 436,168 204,168", labelAt: { x: 320, y: 114 } }
            ]
          },
          {
            id: "fan-left",
            name: "左侧风扇",
            description: "离心风扇与出风口。异响多为轴承磨损或异物；转速异常需结合温控策略判断。",
            knowledgeTags: ["风扇", "异响", "转速", "积灰", "轴承", "出风口"],
            faultCategories: ["THERMAL"],
            viewId: "LAPTOP_INNER",
            hotspots: [
              {
                id: "fan-left-oct",
                points: "172,71 205,84 218,118 205,152 172,165 139,152 126,118 139,84",
                labelAt: { x: 172, y: 118 }
              }
            ]
          },
          {
            id: "fan-right",
            name: "右侧风扇",
            description: "与左侧风扇共同构成双风扇散热。单侧停转会导致一侧明显过热。",
            knowledgeTags: ["风扇", "双风扇", "停转", "过热", "异响"],
            faultCategories: ["THERMAL"],
            viewId: "LAPTOP_INNER",
            hotspots: [
              {
                id: "fan-right-oct",
                points: "468,71 501,84 514,118 501,152 468,165 435,152 422,118 435,84",
                labelAt: { x: 468, y: 118 }
              }
            ]
          },
          {
            id: "ssd",
            name: "固态硬盘（M.2）",
            description: "M.2 NVMe 固态硬盘。故障表现为掉盘、识别不到、系统卡死；更换后需重装系统并迁移数据。",
            knowledgeTags: ["固态硬盘", "SSD", "M.2", "NVMe", "掉盘", "识别不到", "系统卡"],
            faultCategories: ["STORAGE"],
            viewId: "LAPTOP_INNER",
            hotspots: [
              { id: "ssd-m2", points: "248,228 370,228 370,262 248,262", labelAt: { x: 309, y: 245 } }
            ]
          },
          {
            id: "memory",
            name: "内存插槽",
            description: "SO-DIMM 内存插槽。故障表现为开机报警、蓝屏、容量识别不全；需确认频率与代际匹配。",
            knowledgeTags: ["内存", "SO-DIMM", "蓝屏", "开机报警", "容量识别"],
            faultCategories: ["STORAGE", "POWER"],
            viewId: "LAPTOP_INNER",
            hotspots: [
              { id: "ram-slots", points: "116,228 228,228 228,276 116,276", labelAt: { x: 172, y: 252 } }
            ]
          },
          {
            id: "laptop-battery",
            name: "电池总成",
            description: "三电芯锂聚合物电池。鼓包属高危（立即停用）；续航骤降/必须插电开机多为电池或供电电路问题。",
            knowledgeTags: ["电池", "续航", "鼓包", "必须插电", "供电", "电池健康"],
            faultCategories: ["POWER", "CHARGING"],
            viewId: "LAPTOP_INNER",
            hotspots: [
              { id: "laptop-battery-pack", points: "114,282 526,282 526,408 114,408", labelAt: { x: 320, y: 345 } }
            ]
          },
          {
            id: "laptop-speakers",
            name: "扬声器",
            description: "左右扬声器单元。故障表现为单边无声、破音；需确认音腔密封与排线。",
            knowledgeTags: ["扬声器", "单边无声", "破音", "音腔"],
            faultCategories: ["AUDIO"],
            viewId: "LAPTOP_INNER",
            hotspots: [
              { id: "speaker-l", points: "114,410 206,410 206,442 114,442", labelAt: { x: 160, y: 426 } },
              { id: "speaker-r", points: "434,410 526,410 526,442 434,442", labelAt: { x: 480, y: 426 } }
            ]
          }
        ]
      }
    ]
  }
];

/** 资源标识 → 打包后的静态资源 URL（Vite `?url`，构建期确定，不带运行时拼接）。 */
export const DEVICE_RESOURCES: Record<string, string> = {
  "phone-front": phoneFrontUrl,
  "phone-inner": phoneInnerUrl,
  "laptop-top": laptopTopUrl,
  "laptop-inner": laptopInnerUrl,
  "tablet-front": tabletFrontUrl,
  "tablet-inner": tabletInnerUrl
};

/** 把品牌/型号归一成可匹配的小写串（保留中文，去掉多余分隔符）。 */
export function normalizeModelText(brand: string | null | undefined, model: string | null | undefined): string {
  return `${brand ?? ""} ${model ?? ""}`
    .normalize("NFKC")
    .toLowerCase()
    .replace(/[_/\\]+/g, " ")
    .replace(/\s+/g, " ")
    .trim();
}

/**
 * 设备类型（结构图选择的第一道闸门）。
 *
 * <p>`TABLET` / `WEARABLE` 是**明确不支持**的类型：它们必须能被识别出来，
 * 才能给出"暂无结构图"而不是"按品牌猜一个手机图"。
 */
export type InferredDeviceType = DeviceType | "WEARABLE" | "UNKNOWN";

/**
 * 类型关键词（小写、包含即命中）。
 *
 * <p>顺序即优先级：**先排除非目标类型，再认目标类型**。
 * 反例（P1-5 的根因）：`iPad Pro` → 型号不含任何手机片段，但品牌 `apple` 在手机族的
 * `brandPatterns` 里，于是被兜底成手机。因此类型判定必须在族匹配**之前**完成，
 * 且品牌不能参与"跨类型"的兜底。
 */
const TABLET_HINTS = [
  "ipad", "tablet", "平板", "matepad", "mate pad", "magicpad", "honor pad",
  "mi pad", "mipad", "redmi pad", "galaxy tab", "surface pro", "surface go", "yoga tab"
];
const WEARABLE_HINTS = [
  "watch", "手表", "手环", "wear os", "wearos", "galaxy fit", "mi band", "redmi band",
  "fitbit", "garmin", "智能穿戴"
];
const LAPTOP_HINTS = [
  "macbook", "thinkpad", "think book", "thinkbook", "laptop", "matebook", "legion",
  "ideapad", "yoga", "zenbook", "redmibook", "magicbook", "笔记本", "游戏本", "notebook",
  "xps", "vaio", "surface laptop"
];
const PHONE_HINTS = [
  "iphone", "phone", "手机", "pixel", "redmi", "xiaomi", "honor", "nova", "oneplus",
  "realme", "meizu", "oppo", "vivo", "努比亚", "魅族", "荣耀", "小米", "华为", "galaxy s",
  "galaxy note", "find x", "mate "
];

/**
 * `\bpad\b` 单独处理：`iPad` / `Mi Pad` 是平板，而 `ThinkPad` 是笔记本。
 * 词边界能把两者分开（`thinkpad` 的 `pad` 前没有边界）。
 */
const TABLET_PAD_WORD = /\bpad\b/;

function matchesAny(text: string, hints: readonly string[]): boolean {
  return hints.some((hint) => text.includes(hint));
}

/** 把外部声明的设备类型归一；不认识的值返回 null（不猜）。 */
function normalizeDeclaredType(value: string | null | undefined): DeviceType | null {
  if (!value) {
    return null;
  }
  const text = value.trim().toUpperCase();
  if (text === "PHONE" || text === "LAPTOP" || text === "TABLET") {
    return text;
  }
  return null;
}

/**
 * 推断设备类型（**结构图选择的第一优先级**）。
 *
 * <p>判定顺序（任何一步命中即返回，后面的步骤不再参与）：
 * <ol>
 *   <li>调用方显式声明的 `declaredType`（将来工单设备表若补 `device_type` 列，直接用它）；</li>
 *   <li>型号/品牌文本里的**不支持类型**关键词：平板 → `TABLET`、手表/手环 → `WEARABLE`；</li>
 *   <li>笔记本关键词 → `LAPTOP`；手机关键词 → `PHONE`；</li>
 *   <li>以上都没有时：只有**型号非空**且品牌在受支持族里只出现一次，才用品牌推断类型
 *       （例如 OPPO 只覆盖手机族）。品牌跨族（Apple 同时是手机+笔记本）一律 `UNKNOWN`。</li>
 * </ol>
 *
 * <p>为什么"型号为空"直接 `UNKNOWN`：只有品牌时无法区分 Apple 的手机/平板/手表/笔记本，
 * 猜一个比说"暂无结构图"更糟——技师会照着错误的图找不存在的部件。
 */
export function inferDeviceType(
  brand: string | null | undefined,
  model: string | null | undefined,
  declaredType?: string | null
): InferredDeviceType {
  const declared = normalizeDeclaredType(declaredType);
  if (declared) {
    return declared;
  }
  const modelText = normalizeModelText("", model);
  const text = normalizeModelText(brand, model);
  if (!text) {
    return "UNKNOWN";
  }
  if (matchesAny(text, TABLET_HINTS) || TABLET_PAD_WORD.test(text)) {
    return "TABLET";
  }
  if (matchesAny(text, WEARABLE_HINTS)) {
    return "WEARABLE";
  }
  if (matchesAny(text, LAPTOP_HINTS)) {
    return "LAPTOP";
  }
  if (matchesAny(text, PHONE_HINTS)) {
    return "PHONE";
  }
  if (!modelText) {
    // 只有品牌：不做类型猜测（见方法注释最后一段）。
    return "UNKNOWN";
  }
  const brandText = normalizeModelText(brand, "");
  if (!brandText) {
    return "UNKNOWN";
  }
  const types = new Set(
    DEVICE_FAMILIES.filter((family) => family.brandPatterns.some((pattern) => brandText.includes(pattern)))
      .map((family) => family.deviceType)
  );
  return types.size === 1 ? (Array.from(types)[0] as DeviceType) : "UNKNOWN";
}

/**
 * 匹配型号族。
 *
 * <p>**类型优先**：先由 {@link inferDeviceType} 定类型，再只在同类型的族里匹配型号片段，
 * 最后才用同类型的品牌兜底。品牌**不能**把设备带到另一个类型（P1-5 的根因）。
 *
 * <p>命中即返回，并带上"命中了哪个片段"，让页面能解释"为什么给你看这张图"。
 */
export function matchDeviceFamily(
  brand: string | null | undefined,
  model: string | null | undefined,
  declaredType?: string | null
): DeviceGraphMatch | null {
  const type = inferDeviceType(brand, model, declaredType);
  if (type !== "PHONE" && type !== "LAPTOP" && type !== "TABLET") {
    // 手表/未知：宁可显示"暂无结构图"，也不能跨类型借用别的图。
    return null;
  }
  const text = normalizeModelText(brand, model);
  if (!text) {
    return null;
  }
  const families = DEVICE_FAMILIES.filter((family) => family.deviceType === type);
  for (const family of families) {
    for (const pattern of family.modelPatterns) {
      if (text.includes(pattern)) {
        return { family, matchedOn: `型号包含「${pattern}」`, defaultViewId: family.views[0].viewId };
      }
    }
  }
  for (const family of families) {
    for (const pattern of family.brandPatterns) {
      if (text.includes(pattern)) {
        return { family, matchedOn: `品牌包含「${pattern}」（该品牌仅覆盖${family.label}）`, defaultViewId: family.views[0].viewId };
      }
    }
  }
  return null;
}

/**
 * 没有结构图时的**具体原因**（页面用它给出可理解的说明，而不是一句"不支持"）。
 *
 * @returns `type` 为推断出的设备类型；`reason` 为面向技师的一句话
 */
export function describeDeviceGraphGap(
  brand: string | null | undefined,
  model: string | null | undefined
): { type: InferredDeviceType; reason: string } {
  const type = inferDeviceType(brand, model);
  switch (type) {
    case "TABLET":
      return { type, reason: "识别为平板电脑，但型号不在已收录的结构族片段里（可在结构目录补充型号关键词）。" };
    case "WEARABLE":
      return { type, reason: "识别为手表/手环：当前未提供可穿戴设备的结构图。" };
    case "UNKNOWN":
      return {
        type,
        reason: "无法确定设备类型（型号为空或不在已识别范围内）：不做按品牌的猜测，避免展示错误结构。"
      };
    default:
      return { type, reason: "该型号没有匹配到已支持的结构族。" };
  }
}

/** 按视图取组件顺序（数组顺序 = 渲染层级，后面的覆盖前面的点击）。 */
export function componentsOf(match: DeviceGraphMatch, viewId: string) {
  const view = match.family.views.find((item) => item.viewId === viewId);
  return view ? view.components : [];
}
