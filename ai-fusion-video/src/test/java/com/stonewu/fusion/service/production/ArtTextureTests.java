package com.stonewu.fusion.service.production;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ArtTextureTests {
    private final ObjectMapper json = new ObjectMapper();
    private final Runnable active = () -> {
    };

    // 上下明暗反差决定绿色通道，切换渲染坐标系不应翻转 X，也不能丢掉原抠图的透明度。
    @Test
    void changesOnlyTheVerticalNormalAndKeepsAlpha() {
        var spec = json.createObjectNode().put("mode", "heightNormal").put("strengthTenths", 10);
        for (String convention : List.of("openGl", "directX")) {
            var image = new BufferedImage(1, 3, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0, 1, 0x80000000);
            image.setRGB(0, 2, 0xffffffff);
            ArtTexture.apply(image, spec.put("convention", convention), active);
            assertThat(image.getRGB(0, 0)).isEqualTo(0x008080ff);
            assertThat(image.getRGB(0, 1)).isEqualTo(convention.equals("openGl") ? 0x8080dada : 0x808025da);
        }
    }

    @Test
    void transparentTileEdgesDoNotTintTheVisibleSide() {
        var image = new BufferedImage(3, 1, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 0xffff0000);
        image.setRGB(1, 0, 0xff008000);
        image.setRGB(2, 0, 0x000000ff);
        ArtTexture.apply(image, json.createObjectNode().put("mode", "seamlessTile").put("band", 12), active);
        assertThat(image.getRGB(0, 0)).isEqualTo(0x80ff0000);
        assertThat(image.getRGB(2, 0)).isEqualTo(0x80ff0000);
        assertThat(image.getRGB(1, 0)).isEqualTo(0xff008000);
    }

    // 黑底和白底混合后的同一半透明前景必须还原为同色，超界通道应截断而非溢出。
    @Test
    void recoversTheSameForegroundFromEitherMatte() {
        for (String matte : List.of("white", "black")) {
            var image = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0, 0, matte.equals("white") ? 0x80ff7fbf : 0x80800040);
            image.setRGB(1, 0, 0x0000ffff);
            ArtTexture.apply(image, json.createObjectNode().put("mode", "removeMatte").put("matte", matte), active);
            assertThat(image.getRGB(0, 0)).isEqualTo(0x80ff0080);
            assertThat(image.getRGB(1, 0)).isZero();
        }
    }

    @Test
    void refusesUnknownOperationsMixedFieldsAndInvalidUnits() {
        for (ObjectNode spec : List.of(json.createObjectNode().put("mode", "custom"),
                json.createObjectNode().put("mode", "seamlessTile").put("band", 51),
                json.createObjectNode().put("mode", "seamlessTile").put("band", 1.5),
                json.createObjectNode().put("mode", "removeMatte").put("matte", "black").put("band", 10),
                json.createObjectNode().put("mode", "heightNormal").put("strengthTenths", 0).put("convention", "openGl"))) {
            assertThatThrownBy(() -> ArtTexture.validate(spec)).isInstanceOf(BusinessException.class);
        }
    }
}
