package com.stonewu.fusion.service.editor;

import com.stonewu.fusion.mapper.editor.EditorArtifactMapper;
import com.stonewu.fusion.service.storage.LegacyMediaRoot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ArtifactFilesTests {
    // 使用实际映射根目录，防止工程正文、个人图层和暂存文件随公开媒体目录一起发布。
    @Test
    void refusesPublicStorageIncludingLinksToAnExistingAncestor(@TempDir Path directory) throws IOException {
        var media = Files.createDirectory(directory.resolve("media"));
        var alias = Files.createSymbolicLink(directory.resolve("linked"), media);
        var root = mock(LegacyMediaRoot.class);
        when(root.path()).thenReturn(media);
        var mapper = mock(EditorArtifactMapper.class);
        for (var path : new Path[]{media, directory, media.resolve("private"), alias.resolve("private")}) {
            assertThatThrownBy(() -> new ArtifactFiles(mapper, path, 0, root))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("公开媒体目录");
        }
        var files = new ArtifactFiles(mapper, directory.resolve("media-private"), 0, root);
        byte[] bytes = {1, 2, 3};
        String digest = files.publish(1, bytes, sha -> sha);
        assertThat(files.read(1, digest)).isEqualTo(bytes);
    }
}
