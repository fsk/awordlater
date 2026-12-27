package life.awordlater.account.mapper;

import life.awordlater.account.entity.AccountEntity;
import life.awordlater.shared.mapper.CentralMapperConfig;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface AccountMapper {

  @Mapping(target = "email", source = "email")
  @Mapping(target = "passwordHash", source = "passwordHash")
  @Mapping(target = "timeZone", source = "timeZone")
  @Mapping(target = "premium", source = "premium")
  AccountEntity toEntity(String email, String passwordHash, String timeZone, boolean premium);
}
