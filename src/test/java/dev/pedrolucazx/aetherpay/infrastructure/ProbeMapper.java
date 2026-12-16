package dev.pedrolucazx.aetherpay.infrastructure;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/** Mapper so de teste: exercita a leitura MyBatis -> MySQL em {@link DatasourceCompatibilityIT}. */
@Mapper
interface ProbeMapper {

	@Select("SELECT label FROM it_probe WHERE id = #{id}")
	String labelById(long id);
}
