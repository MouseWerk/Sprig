import SwiftUI

// SwiftUI port of the default flower from components/GrowingPlant.tsx
// (species 0), drawn in the same 120 × 120 coordinate space so the Live
// Activity shows the exact plant the focus screen grows.

private let stemSamples = 48

private func cubic(_ a: CGFloat, _ c1: CGFloat, _ c2: CGFloat, _ d: CGFloat, _ t: CGFloat) -> CGFloat {
  let u = 1 - t
  return u * u * u * a + 3 * u * u * t * c1 + 3 * u * t * t * c2 + t * t * t * d
}

private let stemPoints: [CGPoint] = (0...stemSamples).map { i in
  let t = CGFloat(i) / CGFloat(stemSamples)
  return CGPoint(x: cubic(60, 50, 70, 57, t), y: cubic(104, 82, 56, 24, t))
}

private struct Leaf { let t: CGFloat; let angle: CGFloat; let size: CGFloat; let opacity: Double }

private let leaves: [Leaf] = [
  Leaf(t: 0.06, angle: -168, size: 0.55, opacity: 0.7),
  Leaf(t: 0.06, angle: -12, size: 0.55, opacity: 0.7),
  Leaf(t: 0.3, angle: -26, size: 0.95, opacity: 0.95),
  Leaf(t: 0.45, angle: -154, size: 1.1, opacity: 0.8),
  Leaf(t: 0.6, angle: -22, size: 1.0, opacity: 0.95),
  Leaf(t: 0.74, angle: -158, size: 0.8, opacity: 0.8),
]

private func clamp01(_ v: CGFloat) -> CGFloat { max(0, min(1, v)) }
private func ease(_ k: CGFloat) -> CGFloat { 1 - (1 - k) * (1 - k) }

// M0 0 C5 -6, 14 -7, 19 -1 C14 6, 5 5, 0 0 Z
private func almondLeaf() -> Path {
  var p = Path()
  p.move(to: .zero)
  p.addCurve(to: CGPoint(x: 19, y: -1), control1: CGPoint(x: 5, y: -6), control2: CGPoint(x: 14, y: -7))
  p.addCurve(to: .zero, control1: CGPoint(x: 14, y: 6), control2: CGPoint(x: 5, y: 5))
  p.closeSubpath()
  return p
}

private func ellipse(cx: CGFloat, cy: CGFloat, rx: CGFloat, ry: CGFloat) -> Path {
  Path(ellipseIn: CGRect(x: cx - rx, y: cy - ry, width: rx * 2, height: ry * 2))
}

private func placed(_ path: Path, x: CGFloat, y: CGFloat, degrees: CGFloat, scale: CGFloat = 1) -> Path {
  let t = CGAffineTransform(translationX: x, y: y)
    .rotated(by: degrees * .pi / 180)
    .scaledBy(x: scale, y: scale)
  return path.applying(t)
}

// A filled or stroked part of the drawing, scaled from 120-space to the frame.
private struct Part: Shape {
  let make: () -> Path
  func path(in rect: CGRect) -> Path {
    let s = min(rect.width, rect.height) / 120
    return make().applying(
      CGAffineTransform(translationX: rect.midX - 60 * s, y: rect.midY - 60 * s).scaledBy(x: s, y: s))
  }
}

struct PlantView: View {
  var progress: Double
  var wilted: Bool = false
  var color: Color
  var soil: Color

  var body: some View {
    GeometryReader { geo in
      let s = min(geo.size.width, geo.size.height) / 120
      ZStack {
        Part { ellipse(cx: 60, cy: 105, rx: 17, ry: 4.5) }.fill(soil)
        if wilted { wiltedPlant(s) } else { growingPlant(s) }
      }
    }
    .aspectRatio(1, contentMode: .fit)
    .accessibilityHidden(true)
  }

  @ViewBuilder
  private func growingPlant(_ s: CGFloat) -> some View {
    let p = clamp01(CGFloat(progress))
    let stemFrac = min(1, 0.14 + 0.86 * pow(p, 0.85))
    let lastIdx = max(1, Int((stemFrac * CGFloat(stemSamples)).rounded()))
    let tip = stemPoints[lastIdx]
    let budK = clamp01((p - 0.7) / 0.14)
    let bloomK = clamp01((p - 0.86) / 0.14)

    Part {
      var path = Path()
      path.addLines(Array(stemPoints[0...lastIdx]))
      return path
    }
    .stroke(color, style: StrokeStyle(lineWidth: 3.6 * s, lineCap: .round, lineJoin: .round))

    ForEach(Array(leaves.enumerated()), id: \.offset) { _, leaf in
      let k = ease(clamp01((stemFrac - leaf.t - 0.02) / (leaf.t < 0.1 ? 0.06 : 0.1)))
      if k >= 0.03 {
        let at = stemPoints[min(stemSamples, Int((leaf.t * CGFloat(stemSamples)).rounded()))]
        Part { placed(almondLeaf(), x: at.x, y: at.y, degrees: leaf.angle, scale: k * leaf.size) }
          .fill(color.opacity(leaf.opacity))
      }
    }

    if bloomK > 0 {
      let bs = ease(bloomK)
      Part {
        var path = Path()
        for angle in stride(from: 0.0, to: 360.0, by: 72.0) {
          path.addPath(placed(ellipse(cx: 0, cy: -7, rx: 4.2, ry: 7.2), x: tip.x, y: tip.y, degrees: angle, scale: bs))
        }
        return path
      }
      .fill(color.opacity(0.5))
      Part { ellipse(cx: tip.x, cy: tip.y, rx: 3 * bs, ry: 3 * bs) }.fill(color)
    } else if budK > 0 {
      Part { ellipse(cx: tip.x, cy: tip.y, rx: 3.5 * ease(budK), ry: 3.5 * ease(budK)) }
        .fill(color.opacity(0.9))
    }
  }

  @ViewBuilder
  private func wiltedPlant(_ s: CGFloat) -> some View {
    Part {
      var path = Path()
      path.move(to: CGPoint(x: 60, y: 104))
      path.addCurve(to: CGPoint(x: 72, y: 60), control1: CGPoint(x: 54, y: 84), control2: CGPoint(x: 60, y: 66))
      path.addCurve(to: CGPoint(x: 87, y: 67), control1: CGPoint(x: 80, y: 56), control2: CGPoint(x: 87, y: 59))
      return path
    }
    .stroke(color, style: StrokeStyle(lineWidth: 3.6 * s, lineCap: .round))
    Part { placed(almondLeaf(), x: 58, y: 82, degrees: 150) }.fill(color.opacity(0.75))
    Part { placed(almondLeaf(), x: 64, y: 70, degrees: 28, scale: 0.9) }.fill(color.opacity(0.6))
    Part { ellipse(cx: 87, cy: 74, rx: 3.4, ry: 6.5) }.fill(color.opacity(0.55))
    Part {
      var path = Path()
      path.addPath(placed(ellipse(cx: -3.5, cy: 6, rx: 3, ry: 6), x: 87, y: 67, degrees: 20))
      path.addPath(placed(ellipse(cx: 3.5, cy: 6, rx: 3, ry: 6), x: 87, y: 67, degrees: -20))
      return path
    }
    .fill(color.opacity(0.4))
    Part { ellipse(cx: 76, cy: 102, rx: 3.4, ry: 1.6) }.fill(color.opacity(0.35))
    Part { ellipse(cx: 92, cy: 100, rx: 3, ry: 1.4) }.fill(color.opacity(0.3))
  }
}
