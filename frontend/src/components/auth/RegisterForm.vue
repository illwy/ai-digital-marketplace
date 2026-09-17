<script setup lang="ts">
import { reactive, ref, onUnmounted } from 'vue'
import { sendEmailCode } from '../../api/auth'
import { formatApiError } from '../../api/http'

const props = defineProps<{
  loading: boolean
  errorMessage: string
}>()

const emit = defineEmits<{
  submit: [payload: { username: string; email: string; password: string; emailCode: string; nickname: string }]
}>()

const form = reactive({
  username: '',
  password: '',
  nickname: '',
  email: '',
  emailCode: '',
})
const sendingCode = ref(false)
const countdown = ref(0)
const sendError = ref('')
let timer: number | undefined
async function onSendCode(): Promise<void> {
  if (!form.email || countdown.value > 0) return
  sendingCode.value = true
  sendError.value = ''
  try {
    await sendEmailCode(form.email.trim())
    countdown.value = 60
    if (timer) window.clearInterval(timer)
    timer = window.setInterval(() => {
      countdown.value -= 1
      if (countdown.value <= 0 && timer) {
        window.clearInterval(timer)
        timer = undefined
      }
    }, 1000)
  } catch (error) {
    sendError.value = formatApiError(error)
  } finally {
    sendingCode.value = false
  }
}
onUnmounted(() => { if (timer) window.clearInterval(timer) })

function onSubmit(): void {
  emit('submit', {
    username: form.username.trim(),
    email: form.email.trim(),
    password: form.password,
    emailCode: form.emailCode.trim(),
    nickname: form.nickname.trim(),
  })
}
</script>

<template>
  <el-form class="auth-form" label-position="top" @submit.prevent="onSubmit">
    <el-form-item label="用户名">
      <el-input v-model="form.username" autocomplete="username" maxlength="32" placeholder="字母数字下划线，3-32 位" />
    </el-form-item>
    <el-form-item label="邮箱">
      <el-input v-model="form.email" type="email" autocomplete="email" placeholder="用于接收注册验证码" />
    </el-form-item>
    <el-form-item label="邮箱验证码">
      <div class="code-row">
        <el-input v-model="form.emailCode" maxlength="6" placeholder="6位验证码" />
        <el-button :loading="sendingCode" :disabled="!form.email || countdown > 0" @click="onSendCode">
          {{ countdown > 0 ? countdown + 's 后重发' : '获取验证码' }}
        </el-button>
      </div>
    </el-form-item>
    <el-form-item label="密码">
      <el-input
        v-model="form.password"
        type="password"
        show-password
        autocomplete="new-password"
        maxlength="64"
        placeholder="至少 8 位"
      />
    </el-form-item>
    <el-form-item label="昵称（可选）">
      <el-input v-model="form.nickname" maxlength="64" />
    </el-form-item>
    <p v-if="props.errorMessage" class="auth-form-error">{{ props.errorMessage }}</p>
    <p v-else-if="sendError" class="auth-form-error">{{ sendError }}</p>
    <p v-else-if="countdown > 0" class="auth-form-hint">验证码已发送，请查收邮箱（含垃圾箱）</p>
    <el-button type="primary" native-type="submit" :loading="props.loading" class="auth-form-submit">
      注册
    </el-button>
  </el-form>
</template>

<style scoped>
.auth-form-error {
  color: var(--el-color-danger);
  margin: 0 0 12px;
  font-size: 13px;
}

.auth-form-hint {
  color: var(--mute);
  margin: 0 0 12px;
  font-size: 13px;
}

.auth-form-submit {
  width: 100%;
}

.code-row {
  display: flex;
  gap: 8px;
  width: 100%;
}

.code-row .el-input {
  flex: 1;
}
</style>
