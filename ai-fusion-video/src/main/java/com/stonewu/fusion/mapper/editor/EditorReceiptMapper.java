package com.stonewu.fusion.mapper.editor;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.editor.EditorReceipt;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface EditorReceiptMapper extends BaseMapper<EditorReceipt> {
    List<EditorReceipt> deliveryDecisions(@Param("project") long project, @Param("ids") List<String> ids);
}
