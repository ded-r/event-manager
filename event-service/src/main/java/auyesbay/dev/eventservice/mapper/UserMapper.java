package auyesbay.dev.eventservice.mapper;

import auyesbay.dev.eventservice.dto.user.UserResponse;
import auyesbay.dev.eventservice.entity.User;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface UserMapper {
    UserResponse toResponse(User user);
}
