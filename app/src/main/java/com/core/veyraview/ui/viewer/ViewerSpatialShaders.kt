package com.core.veyraview.ui.viewer

// HDRNet sampling follows google/hdrnet (Copyright 2016 Google Inc., Apache-2.0).
// Adapted to AGSL with a packed RGB atlas and the original learned piecewise guide.
internal val HdrNetShader: String = """
    uniform shader spatialAtlas;
    uniform float2 mediaSize;
    uniform float4 guideCcm[3];
    uniform float3 guideShifts[16];
    uniform float3 guideSlopes[16];
    uniform float4 guideMix;

    float hdrGuide(float3 rgb) {
        float4 color = float4(rgb, 1.0);
        float3 channels = float3(dot(color, guideCcm[0]), dot(color, guideCcm[1]), dot(color, guideCcm[2]));
        float3 curves = float3(0.0);
        for (int i = 0; i < 16; ++i) {
            curves += guideSlopes[i] * max(channels - guideShifts[i], 0.0);
        }
        return clamp(dot(float4(curves, 1.0), guideMix), 0.0, 1.0);
    }

    float3 hdrSlice(float2 xy, float depth, float plane) {
        float z = floor(depth);
        float f = depth - z;
        float w0 = max(0.0, 1.0 - sqrt(f * f + 0.00000001));
        float d1 = 1.0 - f;
        float w1 = max(0.0, 1.0 - sqrt(d1 * d1 + 0.00000001));
        float first = (plane * ${HdrGridDepth}.0 + clamp(z, 0.0, ${HdrGridDepth - 1}.0)) * ${HdrGridEdge}.0;
        float next = (plane * ${HdrGridDepth}.0 + clamp(z + 1.0, 0.0, ${HdrGridDepth - 1}.0)) * ${HdrGridEdge}.0;
        return float3(spatialAtlas.eval(xy + float2(0.0, first)).rgb) * w0 +
               float3(spatialAtlas.eval(xy + float2(0.0, next)).rgb) * w1;
    }

    float3 applyHdrNet(float3 rgb, float2 xy) {
        float3 encoded = spatialEncode(rgb);
        float2 cell = clamp(xy / mediaSize * ${HdrGridEdge}.0, 0.5, ${HdrGridEdge - 1}.5);
        float depth = hdrGuide(encoded) * ${HdrGridDepth}.0 - 0.5;
        float3 mapped = hdrSlice(cell, depth, 0.0) * encoded.r +
                        hdrSlice(cell, depth, 1.0) * encoded.g +
                        hdrSlice(cell, depth, 2.0) * encoded.b +
                        hdrSlice(cell, depth, 3.0);
        return spatialDecode(mapped);
    }
"""

// SVDLUT's ICCV 2025 reference kernel (Apache-2.0), adapted to the app's AGSL pipeline.
// Uses continuous X/Y coordinates. The FiveK sRGB checkpoint's spatial residual is
// limited around its reference coordinate before the atlas reaches the shader.
// Each plane stores the contributions to R/G/B after folding the predicted linear weights.
internal val SvdLutShader: String = """
    uniform shader spatialAtlas;
    uniform float2 mediaSize;
    uniform float2 spatialSourceSize;
    uniform float3 svdBias;

    float3 svdPlane(float2 uv, float edge, float offset) {
        return float3(spatialAtlas.eval(uv * (edge - 1.0) + float2(0.5, offset + 0.5)).rgb);
    }

    float3 applySvdLut(float3 rgb, float2 xy) {
        float3 c = spatialEncode(rgb);
        float2 uv = clamp((xy / mediaSize * spatialSourceSize - 0.5) / max(spatialSourceSize - 1.0, 1.0), 0.0, 1.0);
        float3 xc = float3(svdPlane(float2(uv.x, c.r), 17.0, 17.0).r,
                           svdPlane(float2(uv.x, c.g), 17.0, 17.0).g,
                           svdPlane(float2(uv.x, c.b), 17.0, 17.0).b);
        float3 yc = float3(svdPlane(float2(uv.y, c.r), 17.0, 34.0).r,
                           svdPlane(float2(uv.y, c.g), 17.0, 34.0).g,
                           svdPlane(float2(uv.y, c.b), 17.0, 34.0).b);
        float3 mapped = svdPlane(uv, 17.0, 0.0) + xc + yc + svdBias +
                        svdPlane(c.rg, 33.0, 51.0) + svdPlane(c.rb, 33.0, 84.0) +
                        svdPlane(c.gb, 33.0, 117.0);
        // Roll off large corrections smoothly in encoded sRGB while retaining headroom.
        float3 delta = mapped - c;
        float3 headroom = min(mix(c, 1.0 - c, step(0.0, delta)), 0.35);
        return spatialDecode(c + delta * headroom / max(headroom + abs(delta), 0.00001));
    }
"""

internal const val SrgbTransferShader = """
    float3 encodeSrgb(float3 linear) {
        return clamp(mix(1.055 * pow(max(linear, 0.0), float3(1.0 / 2.4)) - 0.055,
                         linear * 12.92, step(linear, float3(0.0031308))), 0.0, 1.0);
    }

    float3 decodeSrgb(float3 encoded) {
        float3 rgb = clamp(encoded, 0.0, 1.0);
        return mix(pow((rgb + 0.055) / 1.055, float3(2.4)),
                   rgb / 12.92, step(rgb, float3(0.04045)));
    }

    float3 spatialEncode(float3 rgb) {
        return encodeSrgb(toLinearSrgb(rgb));
    }

    float3 spatialDecode(float3 encoded) {
        return fromLinearSrgb(decodeSrgb(encoded));
    }
"""
