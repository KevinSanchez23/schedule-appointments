# One EC2 host running deploy/compose.prod.yml, behind CloudFront for HTTPS.
# CI (GitHub Actions, via OIDC: no stored AWS keys) pushes images to ECR and redeploys through SSM.
# State is local and holds the generated passwords: keep it out of git (see .gitignore).

terraform {
  required_version = ">= 1.6"
  required_providers {
    aws    = { source = "hashicorp/aws", version = "~> 6.0" }
    random = { source = "hashicorp/random", version = "~> 3.6" }
    tls    = { source = "hashicorp/tls", version = "~> 4.0" }
  }
}

variable "region" {
  type    = string
  default = "us-east-2" # the only region the AWS organization allows for this account
}

variable "instance_type" {
  type    = string
  default = "m7i-flex.large" # 8 GB: 5 JVMs, Kafka, 4 Postgres and monitoring; allowed on the AWS Free plan
}

variable "github_repo" {
  type    = string
  default = "KevinSanchez23/schedule-appointments"
}

variable "github_oidc_sub_prefix" {
  description = "Start of the OIDC token's sub claim: gh api repos/OWNER/REPO/actions/oidc/customization/sub, field sub_claim_prefix"
  type        = string
  default     = "repo:KevinSanchez23@99674560/schedule-appointments@1487774115" # immutable subject: owner and repo IDs
}

variable "create_github_oidc_provider" {
  description = "false if this AWS account already has the token.actions.githubusercontent.com provider"
  type        = bool
  default     = true
}

provider "aws" {
  region = var.region
  default_tags { tags = { Project = local.name } }
}

locals {
  name         = "schedule-appointments"
  services     = toset(["api-gateway", "scheduling-service", "user-service", "notification-service", "billing-service"])
  param_prefix = "/${local.name}"
  registry     = "${data.aws_caller_identity.me.account_id}.dkr.ecr.${var.region}.amazonaws.com"
}

data "aws_caller_identity" "me" {}

# --- Images ---

resource "aws_ecr_repository" "service" {
  for_each             = local.services
  name                 = "${local.name}/${each.key}"
  image_tag_mutability = "MUTABLE" # CI moves "latest"; deploys use the commit SHA tag
  force_delete         = true
  image_scanning_configuration { scan_on_push = true }
}

resource "aws_ecr_lifecycle_policy" "service" {
  for_each   = aws_ecr_repository.service
  repository = each.value.name
  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Keep the last 10 images"
      selection    = { tagStatus = "any", countType = "imageCountMoreThan", countNumber = 10 }
      action       = { type = "expire" }
    }]
  })
}

# --- Secrets (SSM Parameter Store, read by deploy/up.sh on the host) ---

resource "random_password" "db" {
  for_each = toset(["SCHEDULING", "USERS", "NOTIFICATIONS", "BILLING"])
  length   = 32
  special  = false
}

resource "tls_private_key" "jwt" {
  algorithm = "RSA"
  rsa_bits  = 2048
}

resource "aws_ssm_parameter" "env" {
  name  = "${local.param_prefix}/env"
  type  = "SecureString"
  value = join("\n", [for k, p in random_password.db : "${k}_DB_PASSWORD=${p.result}"])
}

resource "aws_ssm_parameter" "jwt_private_key" {
  name  = "${local.param_prefix}/jwt-private-key"
  type  = "SecureString"
  value = tls_private_key.jwt.private_key_pem_pkcs8 # user-service reads PKCS#8
}

# --- Host ---

resource "aws_iam_role" "host" {
  name = "${local.name}-host"
  assume_role_policy = jsonencode({
    Version   = "2012-10-17"
    Statement = [{ Effect = "Allow", Principal = { Service = "ec2.amazonaws.com" }, Action = "sts:AssumeRole" }]
  })
}

resource "aws_iam_role_policy_attachment" "host" {
  for_each = toset([
    "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore",       # SSM: deploys and shell access, no SSH
    "arn:aws:iam::aws:policy/AmazonEC2ContainerRegistryReadOnly", # pull images
  ])
  role       = aws_iam_role.host.name
  policy_arn = each.value
}

resource "aws_iam_role_policy" "host_params" {
  role = aws_iam_role.host.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = "ssm:GetParameter"
      Resource = "arn:aws:ssm:${var.region}:${data.aws_caller_identity.me.account_id}:parameter${local.param_prefix}/*"
    }]
  })
}

resource "aws_iam_instance_profile" "host" {
  name = "${local.name}-host"
  role = aws_iam_role.host.name
}

data "aws_vpc" "default" { default = true }

data "aws_ec2_managed_prefix_list" "cloudfront" {
  name = "com.amazonaws.global.cloudfront.origin-facing"
}

resource "aws_security_group" "host" {
  name   = "${local.name}-host"
  vpc_id = data.aws_vpc.default.id

  ingress {
    description     = "Gateway, from CloudFront only"
    from_port       = 80
    to_port         = 80
    protocol        = "tcp"
    prefix_list_ids = [data.aws_ec2_managed_prefix_list.cloudfront.id]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

data "aws_ssm_parameter" "al2023" {
  name = "/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64"
}

resource "aws_instance" "host" {
  ami                    = data.aws_ssm_parameter.al2023.value
  instance_type          = var.instance_type
  iam_instance_profile   = aws_iam_instance_profile.host.name
  vpc_security_group_ids = [aws_security_group.host.id]

  user_data = templatefile("${path.module}/user_data.sh.tftpl", {
    region       = var.region
    registry     = local.registry
    param_prefix = local.param_prefix
    repo_url     = "https://github.com/${var.github_repo}.git"
  })

  metadata_options {
    http_tokens                 = "required" # IMDSv2 only
    http_put_response_hop_limit = 1          # containers can't reach the host's AWS credentials
  }

  root_block_device {
    volume_type = "gp3"
    volume_size = 30
    encrypted   = true
  }

  # A newer AMI would replace the host and lose the Postgres volumes
  lifecycle { ignore_changes = [ami, user_data] }

  tags = { Name = local.name }
}

resource "aws_eip" "host" {
  instance = aws_instance.host.id
}

# --- HTTPS in front of the host (default *.cloudfront.net certificate, no domain needed) ---

# Never caches in practice (Spring Security sends no-store), but a cache policy is the only way to forward
# Authorization on every method, and it can only hold headers when max TTL > 0.
resource "aws_cloudfront_cache_policy" "api" {
  name        = "${local.name}-api"
  min_ttl     = 0
  default_ttl = 0
  max_ttl     = 1
  parameters_in_cache_key_and_forwarded_to_origin {
    headers_config {
      header_behavior = "whitelist"
      headers { items = ["Authorization"] }
    }
    cookies_config { cookie_behavior = "none" }
    query_strings_config { query_string_behavior = "all" }
  }
}

data "aws_cloudfront_origin_request_policy" "all_viewer_except_host" {
  name = "Managed-AllViewerExceptHostHeader"
}

resource "aws_cloudfront_distribution" "api" {
  enabled     = true
  comment     = local.name
  price_class = "PriceClass_100"

  origin {
    origin_id   = "host"
    domain_name = aws_eip.host.public_dns
    custom_origin_config {
      http_port              = 80
      https_port             = 443
      origin_protocol_policy = "http-only"
      origin_ssl_protocols   = ["TLSv1.2"]
    }
  }

  default_cache_behavior {
    target_origin_id         = "host"
    viewer_protocol_policy   = "redirect-to-https"
    allowed_methods          = ["GET", "HEAD", "OPTIONS", "PUT", "POST", "PATCH", "DELETE"]
    cached_methods           = ["GET", "HEAD"]
    cache_policy_id          = aws_cloudfront_cache_policy.api.id
    origin_request_policy_id = data.aws_cloudfront_origin_request_policy.all_viewer_except_host.id
  }

  restrictions {
    geo_restriction { restriction_type = "none" }
  }

  viewer_certificate { cloudfront_default_certificate = true }
}

# --- CI: GitHub Actions assumes this role with OIDC, only from the main branch ---

resource "aws_iam_openid_connect_provider" "github" {
  count          = var.create_github_oidc_provider ? 1 : 0
  url            = "https://token.actions.githubusercontent.com"
  client_id_list = ["sts.amazonaws.com"]
}

locals {
  github_oidc_arn = var.create_github_oidc_provider ? aws_iam_openid_connect_provider.github[0].arn : "arn:aws:iam::${data.aws_caller_identity.me.account_id}:oidc-provider/token.actions.githubusercontent.com"
}

resource "aws_iam_role" "github" {
  name = "${local.name}-github-deploy"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Federated = local.github_oidc_arn }
      Action    = "sts:AssumeRoleWithWebIdentity"
      Condition = {
        StringEquals = {
          "token.actions.githubusercontent.com:aud" = "sts.amazonaws.com"
          "token.actions.githubusercontent.com:sub" = "${var.github_oidc_sub_prefix}:ref:refs/heads/main"
        }
      }
    }]
  })
}

resource "aws_iam_role_policy" "github" {
  role = aws_iam_role.github.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      { Effect = "Allow", Action = "ecr:GetAuthorizationToken", Resource = "*" },
      {
        Effect = "Allow"
        Action = [
          "ecr:BatchCheckLayerAvailability", "ecr:BatchGetImage", "ecr:CompleteLayerUpload",
          "ecr:InitiateLayerUpload", "ecr:PutImage", "ecr:UploadLayerPart",
        ]
        Resource = [for r in aws_ecr_repository.service : r.arn]
      },
      {
        Effect = "Allow"
        Action = "ssm:SendCommand"
        Resource = [
          aws_instance.host.arn,
          "arn:aws:ssm:${var.region}::document/AWS-RunShellScript",
        ]
      },
      { Effect = "Allow", Action = "ssm:GetCommandInvocation", Resource = "*" },
    ]
  })
}

# --- Outputs: set the last three as GitHub repository variables ---

output "url" {
  value = "https://${aws_cloudfront_distribution.api.domain_name}"
}

output "AWS_ROLE_ARN" {
  value = aws_iam_role.github.arn
}

output "AWS_REGION" {
  value = var.region
}

output "INSTANCE_ID" {
  value = aws_instance.host.id
}
