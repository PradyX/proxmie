import 'package:proxmie/core/network/api_result.dart';
import 'package:proxmie/features/sign_up/data/signup_api.dart';
import 'package:proxmie/features/sign_up/domain/signup_repository.dart';

class SignUpRepositoryImpl implements SignUpRepository {
  final SignUpApi api;

  SignUpRepositoryImpl(this.api);

  @override
  Future<ApiResult<void>> signUp({
    required String firstName,
    required String lastName,
    required String email,
    required String username,
    required String password,
  }) {
    return api.signUp(
      firstName: firstName,
      lastName: lastName,
      email: email,
      username: username,
      password: password,
    );
  }
}
